package com.connectpay.app.feature.wallet.domain.model

/** Simulated wallet. Amounts are in minor units (e.g. 1000 = 10.00 demo currency). */
data class Wallet(
    val userId: String,
    val balanceMinor: Long,
    val currencyCode: String = "DEMO",
)
