package com.connectpay.app.feature.chat.domain.model

enum class ConversationType { DIRECT, GROUP }

data class Conversation(
    val id: String,
    val participantIds: List<String>,
    val type: ConversationType = ConversationType.DIRECT,
    val title: String? = null,
    val createdBy: String? = null,
    val adminIds: List<String> = emptyList(),
    val lastMessagePreview: String? = null,
    val updatedAtMillis: Long? = null,
)
