package com.connectpay.app.feature.wallet.domain.model

/** Simulated wallet. Amounts are in paise (minor units, e.g. 500000 = ₹5,000.00). */
data class Wallet(
    val userId: String,
    val balanceMinor: Long,
    val currencyCode: String = "INR",
    val initialDemoCredited: Boolean = false,
    val recoveryNeeded: Boolean = false,
)
