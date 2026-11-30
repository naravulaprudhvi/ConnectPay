package com.connectpay.app.feature.wallet.domain.model

/** Simulated wallet. Amounts are in paise (minor units, e.g. 1000000 = ₹10,000.00). */
data class Wallet(
    val userId: String,
    val balanceMinor: Long,
    val currencyCode: String = "INR",
    val initialDemoCredited: Boolean = false,
    val recoveryNeeded: Boolean = false,
    val demoMode: Boolean = true,
)
