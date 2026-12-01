package com.connectpay.app.feature.transactions.domain.model

enum class TransactionStatus { PENDING, COMPLETED, FAILED }

enum class TransactionType {
    DEMO_CREDIT,
    P2P_TRANSFER,
    GROUP_REQUEST_PAYMENT,
    GROUP_COLLECTION_CONTRIBUTION,
    PRO_SUBSCRIPTION,
}

/** Immutable ledger entry. Named WalletTransaction to avoid clashing with Firestore's Transaction. */
data class WalletTransaction(
    val id: String,
    val senderId: String,
    val receiverId: String,
    val amountMinor: Long,
    val status: TransactionStatus,
    val createdAtMillis: Long,
    val type: TransactionType = TransactionType.P2P_TRANSFER,
    val description: String? = null,
    val requestId: String? = null,
    val collectionId: String? = null,
    val isTestTransaction: Boolean = false,
)
