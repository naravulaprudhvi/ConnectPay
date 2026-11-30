package com.connectpay.app.feature.requests.data

import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.FunctionNames
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.requests.domain.model.GroupPaymentRequest
import com.connectpay.app.feature.requests.domain.model.ParticipantPayment
import com.connectpay.app.feature.requests.domain.model.ParticipantPaymentStatus
import com.connectpay.app.feature.requests.domain.model.RequestMode
import com.connectpay.app.feature.requests.domain.model.RequestStatus
import com.connectpay.app.feature.requests.domain.model.ScannedPaymentRequestDetails
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Locale

class FirestorePaymentRequestRepository(
    private val firebase: FirebaseProvider,
) : PaymentRequestRepository {

    override fun observeRequest(requestId: String): Flow<GroupPaymentRequest?> {
        if (!firebase.isConfigured) return flowOf(null)
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.PAYMENT_REQUESTS)
                .document(requestId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.toGroupPaymentRequest())
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeRequestsForConversation(conversationId: String): Flow<List<GroupPaymentRequest>> {
        if (!firebase.isConfigured) return flowOf(emptyList())
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.PAYMENT_REQUESTS)
                .whereEqualTo("conversationId", conversationId)
                .limit(30)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty()
                        .mapNotNull { it.toGroupPaymentRequest() }
                        .sortedByDescending { it.createdAtMillis }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun createGroupPaymentRequest(
        conversationId: String,
        description: String,
        mode: RequestMode,
        totalAmountMinor: Long,
        participantIds: List<String>,
    ): Result<String> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val payload = hashMapOf(
            "conversationId" to conversationId,
            "description" to description.trim(),
            "mode" to mode.name,
            "totalAmountMinor" to totalAmountMinor,
            "participantIds" to participantIds,
        )
        val result = firebase.functions
            .getHttpsCallable(FunctionNames.CREATE_GROUP_PAYMENT_REQUEST)
            .call(payload)
            .await()
        @Suppress("UNCHECKED_CAST")
        val data = result.data as? Map<String, Any?>
        checkNotNull(data?.get("requestId") as? String) { "Missing requestId in server response." }
    }

    override suspend fun getPaymentRequestDetails(qrPayloadOrId: String): Result<ScannedPaymentRequestDetails> =
        suspendRunCatching {
            check(firebase.isConfigured) { "Firebase is not configured." }
            val result = firebase.functions
                .getHttpsCallable(FunctionNames.GET_PAYMENT_REQUEST_DETAILS)
                .call(hashMapOf("qrPayload" to qrPayloadOrId))
                .await()
            @Suppress("UNCHECKED_CAST")
            val data = checkNotNull(result.data as? Map<String, Any?>) { "Invalid server response." }
            ScannedPaymentRequestDetails(
                requestId = data["requestId"] as String,
                conversationId = data["conversationId"] as? String ?: "",
                groupTitle = data["groupTitle"] as? String ?: "Group Chat",
                creatorId = data["creatorId"] as String,
                creatorName = data["creatorName"] as? String ?: "ConnectPay User",
                description = data["description"] as? String ?: "",
                mode = runCatching {
                    RequestMode.valueOf((data["mode"] as? String ?: "EQUAL_SPLIT").uppercase(Locale.US))
                }.getOrDefault(RequestMode.EQUAL_SPLIT),
                totalAmountMinor = (data["totalAmountMinor"] as Number).toLong(),
                collectedAmountMinor = (data["collectedAmountMinor"] as Number).toLong(),
                remainingAmountMinor = (data["remainingAmountMinor"] as Number).toLong(),
                currencyCode = data["currencyCode"] as? String ?: "INR",
                status = runCatching {
                    RequestStatus.valueOf((data["status"] as? String ?: "ACTIVE").uppercase(Locale.US))
                }.getOrDefault(RequestStatus.ACTIVE),
                isExpired = data["isExpired"] as? Boolean ?: false,
                expiresAtMillis = (data["expiresAtMillis"] as Number).toLong(),
                isCreator = data["isCreator"] as? Boolean ?: false,
                isParticipant = data["isParticipant"] as? Boolean ?: false,
                alreadyPaid = data["alreadyPaid"] as? Boolean ?: false,
                canPay = data["canPay"] as? Boolean ?: false,
                expectedAmountMinor = (data["expectedAmountMinor"] as? Number)?.toLong(),
            )
        }

    override suspend fun payGroupPaymentRequest(
        requestId: String,
        amountMinor: Long,
        idempotencyKey: String,
    ): Result<String> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val payload = hashMapOf(
            "requestId" to requestId,
            "amountMinor" to amountMinor,
            "idempotencyKey" to idempotencyKey,
        )
        val result = firebase.functions
            .getHttpsCallable(FunctionNames.PAY_GROUP_PAYMENT_REQUEST)
            .call(payload)
            .await()
        @Suppress("UNCHECKED_CAST")
        val data = result.data as? Map<String, Any?>
        checkNotNull(data?.get("transactionId") as? String) { "Missing transactionId in server response." }
    }

    private fun DocumentSnapshot.toGroupPaymentRequest(): GroupPaymentRequest? {
        if (!exists()) return null
        val conversationId = getString("conversationId") ?: return null
        val creatorId = getString("creatorId") ?: return null
        val mode = runCatching {
            RequestMode.valueOf((getString("mode") ?: "EQUAL_SPLIT").uppercase(Locale.US))
        }.getOrDefault(RequestMode.EQUAL_SPLIT)
        val status = runCatching {
            RequestStatus.valueOf((getString("status") ?: "ACTIVE").uppercase(Locale.US))
        }.getOrDefault(RequestStatus.ACTIVE)

        @Suppress("UNCHECKED_CAST")
        val rawParticipants = get("participants") as? Map<String, Any?> ?: emptyMap()
        val participants = rawParticipants.values.mapNotNull { entry ->
            @Suppress("UNCHECKED_CAST")
            val m = entry as? Map<String, Any?> ?: return@mapNotNull null
            val uid = m["uid"] as? String ?: return@mapNotNull null
            val partStatus = runCatching {
                ParticipantPaymentStatus.valueOf((m["status"] as? String ?: "PENDING").uppercase(Locale.US))
            }.getOrDefault(ParticipantPaymentStatus.PENDING)
            ParticipantPayment(
                uid = uid,
                username = m["username"] as? String ?: "Member",
                expectedAmountMinor = (m["expectedAmountMinor"] as? Number)?.toLong(),
                paidAmountMinor = (m["paidAmountMinor"] as? Number)?.toLong() ?: 0L,
                status = partStatus,
                paidAtMillis = (m["paidAt"] as? Timestamp)?.toDate()?.time,
                transactionId = m["transactionId"] as? String,
            )
        }.sortedBy { it.username.lowercase(Locale.US) }

        return GroupPaymentRequest(
            id = id,
            conversationId = conversationId,
            groupTitle = getString("groupTitle") ?: "Group Chat",
            creatorId = creatorId,
            creatorName = getString("creatorName") ?: "Creator",
            description = getString("description") ?: "",
            mode = mode,
            totalAmountMinor = getLong("totalAmountMinor") ?: 0L,
            collectedAmountMinor = getLong("collectedAmountMinor") ?: 0L,
            remainingAmountMinor = getLong("remainingAmountMinor") ?: 0L,
            currencyCode = getString("currencyCode") ?: "INR",
            status = status,
            qrPayload = getString("qrPayload") ?: "connectpay://pay?requestId=$id",
            createdAtMillis = getTimestamp("createdAt")?.toDate()?.time ?: 0L,
            expiresAtMillis = getTimestamp("expiresAt")?.toDate()?.time ?: 0L,
            participants = participants,
        )
    }
}
