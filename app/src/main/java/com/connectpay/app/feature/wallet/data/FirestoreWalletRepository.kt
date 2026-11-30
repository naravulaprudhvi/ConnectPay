package com.connectpay.app.feature.wallet.data

import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.FunctionNames
import com.connectpay.app.core.network.ConnectPayApiClient
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.util.Collections

class FirestoreWalletRepository(
    private val firebase: FirebaseProvider,
    private val apiClient: ConnectPayApiClient? = null,
) : WalletRepository {

    private val ensureMutex = Mutex()
    private val ensuredUids = Collections.synchronizedSet(HashSet<String>())
    private var inFlightEnsureUid: String? = null
    private var inFlightEnsureDeferred: CompletableDeferred<Result<Unit>>? = null

    override fun observeWallet(userId: String): Flow<Wallet?> {
        if (!firebase.isConfigured) return flowOf(null)
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.WALLETS)
                .document(userId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    if (snapshot == null || !snapshot.exists()) {
                        trySend(null)
                    } else {
                        val balance = snapshot.getLong("balanceMinor") ?: 0L
                        val currency = snapshot.getString("currencyCode") ?: "INR"
                        val credited = snapshot.getBoolean("initialDemoCredited") ?: false
                        val recovery = snapshot.getBoolean("recoveryNeeded") ?: false
                        val demoMode = snapshot.getBoolean("demoMode") ?: true
                        trySend(
                            Wallet(
                                userId = userId,
                                balanceMinor = balance,
                                currencyCode = currency,
                                initialDemoCredited = credited,
                                recoveryNeeded = recovery,
                                demoMode = demoMode,
                            ),
                        )
                    }
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun ensureWallet(): Result<Unit> {
        if (!firebase.isConfigured) return Result.success(Unit)
        val uid = firebase.auth.currentUser?.uid ?: return Result.success(Unit)
        if (uid in ensuredUids) return Result.success(Unit)

        var isOwner = false
        val deferred = ensureMutex.withLock {
            if (uid in ensuredUids) return Result.success(Unit)
            val existing = inFlightEnsureDeferred
            if (existing != null && inFlightEnsureUid == uid) {
                existing
            } else {
                isOwner = true
                CompletableDeferred<Result<Unit>>().also {
                    inFlightEnsureUid = uid
                    inFlightEnsureDeferred = it
                }
            }
        }

        if (!isOwner) {
            return deferred.await()
        }

        val outcome = suspendRunCatching {
            if (apiClient?.isConfigured == true) {
                apiClient.postJson("/api/wallet/ensure", JSONObject())
            } else {
                try {
                    firebase.functions
                        .getHttpsCallable(FunctionNames.ENSURE_WALLET)
                        .call()
                        .await()
                } catch (e: Exception) {
                    val msg = e.message ?: e.localizedMessage ?: ""
                    if (msg.contains("NOT_FOUND", ignoreCase = true) || msg.contains("404", ignoreCase = true)) {
                        throw IllegalStateException(
                            "Wallet backend endpoint is unavailable. Set NOTIFICATION_BACKEND_URL in local.properties to your Render server (or deploy Firebase Functions) and rebuild.",
                            e,
                        )
                    }
                    throw e
                }
            }
            Unit
        }

        ensureMutex.withLock {
            if (outcome.isSuccess) {
                ensuredUids.add(uid)
            }
            if (inFlightEnsureDeferred === deferred) {
                inFlightEnsureUid = null
                inFlightEnsureDeferred = null
            }
        }
        deferred.complete(outcome)
        return outcome
    }

    override suspend fun transfer(
        receiverId: String,
        amountMinor: Long,
        idempotencyKey: String,
    ): Result<String> = transfer(
        receiverId = receiverId,
        amountMinor = amountMinor,
        idempotencyKey = idempotencyKey,
        description = "Direct wallet transfer",
    )

    override suspend fun transfer(
        receiverId: String,
        amountMinor: Long,
        idempotencyKey: String,
        description: String,
    ): Result<String> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        if (apiClient?.isConfigured == true) {
            val res = apiClient.postJson(
                "/api/wallet/transfer",
                JSONObject().apply {
                    put("receiverId", receiverId)
                    put("amountMinor", amountMinor)
                    put("idempotencyKey", idempotencyKey)
                    put("description", description.trim())
                },
            )
            return@suspendRunCatching checkNotNull(res.optString("transactionId").takeIf { it.isNotBlank() }) {
                "Transfer finished without returning a transactionId."
            }
        }
        val payload = hashMapOf(
            "receiverId" to receiverId,
            "amountMinor" to amountMinor,
            "idempotencyKey" to idempotencyKey,
            "description" to description.trim(),
        )
        val result = firebase.functions
            .getHttpsCallable(FunctionNames.TRANSFER_MONEY)
            .call(payload)
            .await()
        @Suppress("UNCHECKED_CAST")
        val data = result.data as? Map<String, Any?>
        checkNotNull(data?.get("transactionId") as? String) {
            "Transfer finished without returning a transactionId."
        }
    }
}
