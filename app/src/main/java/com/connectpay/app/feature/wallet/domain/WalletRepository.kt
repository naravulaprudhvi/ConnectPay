package com.connectpay.app.feature.wallet.domain

import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.flow.Flow

/** Contract only. A Firestore/Functions implementation has NOT been written yet. */
interface WalletRepository {
    fun observeWallet(userId: String): Flow<Wallet?>

    suspend fun ensureWallet(): Result<Unit>

    /**
     * Must call the trusted backend endpoint/function to execute an atomic transfer.
     * Clients never write balances. Returns the new transaction id.
     */
    suspend fun transfer(receiverId: String, amountMinor: Long, idempotencyKey: String): Result<String>

    suspend fun transfer(
        receiverId: String,
        amountMinor: Long,
        idempotencyKey: String,
        description: String,
    ): Result<String> = transfer(receiverId, amountMinor, idempotencyKey)
}
