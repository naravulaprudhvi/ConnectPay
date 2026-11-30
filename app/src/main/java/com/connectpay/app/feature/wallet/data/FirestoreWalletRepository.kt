package com.connectpay.app.feature.wallet.data

import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.FunctionNames
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await

class FirestoreWalletRepository(private val firebase: FirebaseProvider) : WalletRepository {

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
                        trySend(
                            Wallet(
                                userId = userId,
                                balanceMinor = balance,
                                currencyCode = currency,
                                initialDemoCredited = credited,
                                recoveryNeeded = recovery,
                            ),
                        )
                    }
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun ensureWallet(): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured) return@suspendRunCatching Unit
        firebase.functions
            .getHttpsCallable(FunctionNames.ENSURE_WALLET)
            .call()
            .await()
        Unit
    }

    override suspend fun transfer(
        receiverId: String,
        amountMinor: Long,
        idempotencyKey: String,
    ): Result<String> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val payload = hashMapOf(
            "receiverId" to receiverId,
            "amountMinor" to amountMinor,
            "idempotencyKey" to idempotencyKey,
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
