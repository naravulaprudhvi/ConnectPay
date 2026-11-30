package com.connectpay.app.feature.transactions.domain

import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
import kotlinx.coroutines.flow.Flow

/** Contract only. Transactions are read-only for clients and are never auto-deleted. */
interface TransactionRepository {
    fun observeTransactions(userId: String): Flow<List<WalletTransaction>>
}
