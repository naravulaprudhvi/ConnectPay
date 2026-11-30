package com.connectpay.app.feature.chat.data

import android.net.Uri
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.notifications.data.ActiveChatTracker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatSyncCoordinatorTest {

    @Test
    fun `computeTotalUnread sums unread counts across conversations and resets when read`() {
        val convs = listOf(
            Conversation(
                id = "alice_bob",
                participantIds = listOf("alice", "bob"),
                unreadCounts = mapOf("bob" to 5, "alice" to 0),
            ),
            Conversation(
                id = "grp_1",
                participantIds = listOf("alice", "bob", "carol"),
                unreadCounts = mapOf("bob" to 2, "alice" to 1),
            ),
        )

        assertEquals(7, ChatSyncCoordinator.computeTotalUnread(convs, "bob"))
        assertEquals(1, ChatSyncCoordinator.computeTotalUnread(convs, "alice"))
        // Visible conversation excluded if checked separately
        assertEquals(2, ChatSyncCoordinator.computeTotalUnread(convs, "bob", visibleConversationId = "alice_bob"))
    }

    @Test
    fun `ChatSyncCoordinator acknowledges deliveries on connect and retries after transient offline failure`() =
        runBlocking {
            ActiveChatTracker.isAppInForeground = true
            ActiveChatTracker.activeConversationId = null
            val repo = FakeSyncRepo()
            val coordinator = ChatSyncCoordinator(repo)
            try {
                coordinator.startForUser("bob")

                // First emission fails (simulated offline), second reconnect emission retries & succeeds.
                repo.failNextAck = true
                repo.conversationsFlow.emit(
                    listOf(
                        Conversation(
                            id = "alice_bob",
                            participantIds = listOf("alice", "bob"),
                            lastMessageSenderId = "alice",
                            unreadCounts = mapOf("bob" to 3),
                            updatedAtMillis = 1_000L,
                        ),
                    ),
                )
                delay(150)
                assertEquals(3, coordinator.totalUnreadMessages.value)

                repo.failNextAck = false
                repo.conversationsFlow.emit(
                    listOf(
                        Conversation(
                            id = "alice_bob",
                            participantIds = listOf("alice", "bob"),
                            lastMessageSenderId = "alice",
                            unreadCounts = mapOf("bob" to 3),
                            updatedAtMillis = 1_000L,
                        ),
                    ),
                )
                delay(150)
                assertEquals(listOf("alice_bob"), repo.ackedConversations)

                // Reading resets unread count to 0.
                repo.conversationsFlow.emit(
                    listOf(
                        Conversation(
                            id = "alice_bob",
                            participantIds = listOf("alice", "bob"),
                            lastMessageSenderId = "alice",
                            unreadCounts = mapOf("bob" to 0),
                            updatedAtMillis = 2_000L,
                        ),
                    ),
                )
                delay(100)
                assertEquals(0, coordinator.totalUnreadMessages.value)
            } finally {
                coordinator.stop()
            }
        }

    private class FakeSyncRepo : ChatRepository {
        val conversationsFlow = MutableSharedFlow<List<Conversation>>(replay = 1)
        val ackedConversations = mutableListOf<String>()
        var failNextAck = false

        override fun observeConversations(userId: String) = conversationsFlow
        override fun observeConversation(conversationId: String) = MutableStateFlow<Conversation?>(null)
        override fun observeMessages(conversationId: String) = MutableStateFlow<List<Message>>(emptyList())
        override suspend fun getOrCreateConversation(currentUserId: String, otherUserId: String) = Result.success("")
        override suspend fun createGroupConversation(title: String, creatorId: String, memberIds: List<String>) =
            Result.success("")
        override suspend fun sendMessage(
            conversationId: String,
            receiverId: String,
            content: String,
            imageUri: Uri?,
            isGroup: Boolean,
        ) = Result.success(Unit)
        override suspend fun markMessagesAsDelivered(
            conversationId: String,
            messageIds: List<String>,
            currentUserId: String,
            isGroup: Boolean,
        ) = Result.success(Unit)
        override suspend fun markMessagesAsRead(
            conversationId: String,
            messageIds: List<String>,
            currentUserId: String,
            isGroup: Boolean,
        ) = Result.success(Unit)
        override suspend fun clearUnreadCount(conversationId: String, currentUserId: String) = Result.success(Unit)
        override suspend fun acknowledgePendingDeliveriesForConversation(
            conversation: Conversation,
            currentUserId: String,
        ): Result<Int> {
            if (failNextAck) return Result.failure(IllegalStateException("Offline"))
            ackedConversations += conversation.id
            return Result.success(1)
        }
        override suspend fun deleteMessageForMe(conversationId: String, messageId: String, currentUserId: String) =
            Result.success(Unit)
        override suspend fun deleteMessageForEveryone(
            conversationId: String,
            messageId: String,
            currentUserId: String,
            isGroup: Boolean,
        ) = Result.success(Unit)
    }
}
