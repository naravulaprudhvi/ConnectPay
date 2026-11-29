package com.connectpay.app.feature.chat.domain.model

enum class MessageStatus { SENT, DELIVERED, READ }

data class Message(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val receiverId: String,
    val content: String,
    /** Null while the server timestamp is still pending. */
    val sentAtMillis: Long?,
    /** Stamped by the backend as sentAt + 15 days; clients must hide expired messages. */
    val expiresAtMillis: Long?,
    val status: MessageStatus = MessageStatus.SENT,
    val imageUrl: String? = null,
)
