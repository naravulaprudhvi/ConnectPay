package com.connectpay.app.feature.pro.domain.model

enum class ProSubscriptionStatus {
    FREE,
    ACTIVE,
    EXPIRED,
}

data class ProSubscriptionState(
    val plan: String = "FREE",
    val planName: String = "ConnectPay Pro",
    val status: ProSubscriptionStatus = ProSubscriptionStatus.FREE,
    val isProActive: Boolean = false,
    val startedAtMillis: Long? = null,
    val expiresAtMillis: Long? = null,
    val remainingDays: Int = 0,
    val lastPaymentId: String? = null,
    val priceMinor: Long = PRO_PRICE_MINOR,
    val durationDays: Int = PRO_DURATION_DAYS,
) {
    companion object {
        const val PRO_PLAN_ID = "CONNECTPAY_PRO"
        const val PRO_PRICE_MINOR = 100L // ₹1.00
        const val PRO_DURATION_DAYS = 30
    }
}

data class ProPaymentSession(
    val paymentId: String,
    val paymentUrl: String,
    val amountMinor: Long = ProSubscriptionState.PRO_PRICE_MINOR,
    val durationDays: Int = ProSubscriptionState.PRO_DURATION_DAYS,
    val status: String = "PENDING",
    val createdAtMillis: Long = 0L,
    val expiresAtMillis: Long = 0L,
    val completedAtMillis: Long? = null,
    val transactionId: String? = null,
    val subscriptionExpiresAtMillis: Long? = null,
) {
    fun isQrExpired(nowMillis: Long = System.currentTimeMillis()): Boolean =
        status.equals("EXPIRED", ignoreCase = true) ||
            (status.equals("PENDING", ignoreCase = true) && expiresAtMillis > 0L && nowMillis > expiresAtMillis)

    val isCompleted: Boolean
        get() = status.equals("COMPLETED", ignoreCase = true)

    val isFailed: Boolean
        get() = status.equals("FAILED", ignoreCase = true)
}
