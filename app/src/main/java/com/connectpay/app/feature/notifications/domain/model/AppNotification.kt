package com.connectpay.app.feature.notifications.domain.model

enum class NotificationType {
    NEW_MESSAGE,
    GROUP_MESSAGE,
    MONEY_RECEIVED,
    PAYMENT_SENT,
    PAYMENT_FAILED,
    PAYMENT_REQUEST_CREATED,
    PAYMENT_REQUEST_PAID,
    PAYMENT_REQUEST_EXPIRED,
    FRIEND_REQUEST,
    FRIEND_REQUEST_ACCEPTED,
    ACCOUNT_ACTIVITY,
}

data class AppNotification(
    val id: String,
    val type: NotificationType,
    val title: String,
    val body: String,
    val createdAtMillis: Long,
    val isRead: Boolean = false,
    val relatedId: String? = null,
)
