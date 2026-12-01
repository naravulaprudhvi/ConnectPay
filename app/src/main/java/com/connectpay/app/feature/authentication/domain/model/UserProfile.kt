package com.connectpay.app.feature.authentication.domain.model

data class UserProfile(
    val uid: String,
    val username: String,
    val email: String,
    val photoUrl: String? = null,
    val createdAtMillis: Long? = null,
    val subscriptionPlan: String? = null,
    val subscriptionStatus: String? = null,
    val subscriptionStartedAtMillis: Long? = null,
    val subscriptionExpiresAtMillis: Long? = null,
    val lastPaymentId: String? = null,
) {
    fun isProActive(nowMillis: Long = System.currentTimeMillis()): Boolean =
        subscriptionStatus.equals("ACTIVE", ignoreCase = true) &&
            subscriptionExpiresAtMillis != null &&
            subscriptionExpiresAtMillis > nowMillis
}
