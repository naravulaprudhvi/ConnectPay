package com.connectpay.app.feature.chat.domain

import android.net.Uri
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.Message
import kotlinx.coroutines.flow.Flow

interface ChatRepository {
    fun observeConversations(userId: String): Flow<List<Conversation>>
    fun observeConversation(conversationId: String): Flow<Conversation?>
    fun observeMessages(conversationId: String): Flow<List<Message>>
    suspend fun getOrCreateConversation(currentUserId: String, otherUserId: String): Result<String>
    suspend fun createGroupConversation(
        title: String,
        creatorId: String,
        memberIds: List<String>,
    ): Result<String>

    suspend fun sendMessage(
        conversationId: String,
        receiverId: String,
        content: String,
        imageUri: Uri? = null,
        isGroup: Boolean = false,
    ): Result<Unit>

    suspend fun markMessagesAsDelivered(
        conversationId: String,
        messageIds: List<String>,
        currentUserId: String,
        isGroup: Boolean,
    ): Result<Unit>

    suspend fun markMessagesAsRead(
        conversationId: String,
        messageIds: List<String>,
        currentUserId: String,
        isGroup: Boolean,
    ): Result<Unit>

    suspend fun clearUnreadCount(
        conversationId: String,
        currentUserId: String,
    ): Result<Unit>

    suspend fun acknowledgePendingDeliveriesForConversation(
        conversation: Conversation,
        currentUserId: String,
    ): Result<Int>

    suspend fun deleteMessageForMe(
        conversationId: String,
        messageId: String,
        currentUserId: String,
    ): Result<Unit>

    suspend fun deleteMessageForEveryone(
        conversationId: String,
        messageId: String,
        currentUserId: String,
        isGroup: Boolean,
    ): Result<Unit>

    suspend fun clearChatHistoryForMe(
        conversationId: String,
        currentUserId: String,
    ): Result<Int> = Result.success(0)
}
