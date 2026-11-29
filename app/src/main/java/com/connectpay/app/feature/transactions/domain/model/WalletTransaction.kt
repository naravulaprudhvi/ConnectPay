package com.connectpay.app.feature.transactions.domain.model

enum class TransactionStatus { PENDING, COMPLETED, FAILED }

/** Immutable ledger entry. Named WalletTransaction to avoid clashing with Firestore's Transaction. */
data class WalletTransaction(
    val id: String,
    val senderId: String,
    val receiverId: String,
    val amountMinor: Long,
    val status: TransactionStatus,
    val createdAtMillis: Long,
)
