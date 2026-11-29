package com.connectpay.app.feature.chat.domain.model

data class Conversation(
    val id: String,
    val participantIds: List<String>,
    val lastMessagePreview: String? = null,
    val updatedAtMillis: Long? = null,
)
