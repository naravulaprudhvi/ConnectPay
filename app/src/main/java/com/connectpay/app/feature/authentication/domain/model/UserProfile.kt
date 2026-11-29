package com.connectpay.app.feature.authentication.domain.model

data class UserProfile(
    val uid: String,
    val username: String,
    val email: String,
    val photoUrl: String? = null,
    val createdAtMillis: Long? = null,
)
