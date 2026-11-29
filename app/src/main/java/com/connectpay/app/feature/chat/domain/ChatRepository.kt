package com.connectpay.app.feature.chat.domain

import android.net.Uri
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.Message
import kotlinx.coroutines.flow.Flow

interface ChatRepository {
    fun observeConversations(userId: String): Flow<List<Conversation>>
    fun observeMessages(conversationId: String): Flow<List<Message>>
    suspend fun getOrCreateConversation(currentUserId: String, otherUserId: String): Result<String>
    suspend fun sendMessage(
        conversationId: String,
        receiverId: String,
        content: String,
        imageUri: Uri? = null,
    ): Result<Unit>
    suspend fun markConversationDelivered(conversationId: String, currentUserId: String): Result<Unit>
    suspend fun markConversationRead(conversationId: String, currentUserId: String): Result<Unit>
}
