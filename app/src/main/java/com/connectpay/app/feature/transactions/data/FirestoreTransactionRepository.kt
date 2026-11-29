package com.connectpay.app.feature.transactions.data

import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.feature.transactions.domain.TransactionRepository
import com.connectpay.app.feature.transactions.domain.model.TransactionStatus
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
                        val status = runCatching { TransactionStatus.valueOf(rawStatus) }
                            .getOrDefault(TransactionStatus.COMPLETED)
                        val createdAt = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L
                        WalletTransaction(
                            id = doc.id,
                            senderId = senderId,
                            receiverId = receiverId,
                            amountMinor = amountMinor,
                            status = status,
                            createdAtMillis = createdAt,
                        )
                    }.sortedByDescending { it.createdAtMillis }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }
}
