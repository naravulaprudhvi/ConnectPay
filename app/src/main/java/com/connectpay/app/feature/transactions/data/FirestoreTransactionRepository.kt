package com.connectpay.app.feature.transactions.data

import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.feature.transactions.domain.TransactionRepository
import com.connectpay.app.feature.transactions.domain.model.TransactionStatus
import com.connectpay.app.feature.transactions.domain.model.TransactionType
import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import java.util.Locale

class FirestoreTransactionRepository(private val firebase: FirebaseProvider) : TransactionRepository {

    override fun observeTransactions(userId: String): Flow<List<WalletTransaction>> {
        if (!firebase.isConfigured) return flowOf(emptyList())
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.TRANSACTIONS)
                .whereArrayContains("participantIds", userId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        val senderId = doc.getString("senderId") ?: return@mapNotNull null
                        val receiverId = doc.getString("receiverId") ?: return@mapNotNull null
                        val amountMinor = doc.getLong("amountMinor") ?: return@mapNotNull null
                        val rawStatus = doc.getString("status")?.uppercase(Locale.US) ?: "COMPLETED"
                        val status = when (rawStatus) {
                            "SUCCESS", "COMPLETED" -> TransactionStatus.COMPLETED
                            else -> runCatching { TransactionStatus.valueOf(rawStatus) }
                                .getOrDefault(TransactionStatus.COMPLETED)
                        }
                        val rawType = doc.getString("type")?.uppercase(Locale.US)
                            ?: if (senderId == "SYSTEM_DEMO") "DEMO_CREDIT" else "P2P_TRANSFER"
                        val type = runCatching { TransactionType.valueOf(rawType) }
                            .getOrDefault(TransactionType.P2P_TRANSFER)
                        val createdAt = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                        val isTestTx = doc.getBoolean("isTestTransaction")
                            ?: (type == TransactionType.DEMO_CREDIT)
                        WalletTransaction(
                            id = doc.id,
                            senderId = senderId,
                            receiverId = receiverId,
                            amountMinor = amountMinor,
                            status = status,
                            createdAtMillis = createdAt,
                            type = type,
                            description = doc.getString("description"),
                            requestId = doc.getString("requestId"),
                            collectionId = doc.getString("collectionId"),
                            isTestTransaction = isTestTx,
                        )
                    }.sortedByDescending { it.createdAtMillis }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }
}
