package com.connectpay.app.feature.chat.presentation

import android.net.Uri
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.requests.domain.model.GroupPaymentRequest
import com.connectpay.app.feature.requests.domain.model.RequestMode
import com.connectpay.app.feature.requests.domain.model.ScannedPaymentRequestDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `filterNonExpired hides expired messages and keeps valid or pending ones`() {
        val now = 1_000_000L
        val messages = listOf(
            Message("1", "a_b", "a", "b", "expired", 100L, expiresAtMillis = now - 1, status = MessageStatus.SENT),
            Message("2", "a_b", "a", "b", "active", 200L, expiresAtMillis = now + 10_000, status = MessageStatus.READ),
            Message("3", "a_b", "a", "b", "pending", null, expiresAtMillis = null, status = MessageStatus.SENT),
        )

        val result = ChatViewModel.filterNonExpired(messages, nowMillis = now)

        assertEquals(listOf("2", "3"), result.map { it.id })
    }

    @Test
    fun `resolveOtherUserId extracts partner for direct chats and returns null for groups`() {
        assertEquals("bob", ChatViewModel.resolveOtherUserId("alice_bob", "alice"))
        assertEquals("alice", ChatViewModel.resolveOtherUserId("alice_bob", "bob"))
        assertNull(ChatViewModel.resolveOtherUserId("grp_12345678", "alice"))
        assertNull(ChatViewModel.resolveOtherUserId("invalid", "alice"))
    }

    @Test
    fun `MessageStatus canAdvanceTo forbids backwards state transitions`() {
        assertTrue(MessageStatus.SENT.canAdvanceTo(MessageStatus.DELIVERED))
        assertTrue(MessageStatus.SENT.canAdvanceTo(MessageStatus.READ))
        assertTrue(MessageStatus.DELIVERED.canAdvanceTo(MessageStatus.READ))

        assertFalse(MessageStatus.DELIVERED.canAdvanceTo(MessageStatus.SENT))
        assertFalse(MessageStatus.READ.canAdvanceTo(MessageStatus.DELIVERED))
        assertFalse(MessageStatus.READ.canAdvanceTo(MessageStatus.SENT))
        assertFalse(MessageStatus.READ.canAdvanceTo(MessageStatus.READ))
    }

    @Test
    fun `backgrounded chat marks incoming message delivered without marking read until visible`() =
        runTest {
            val chatRepo = FakeChatRepo("alice_bob")
            val vm = ChatViewModel(
                conversationId = "alice_bob",
                authRepository = FakeAuthRepo("bob"),
                userRepository = FakeUserRepo(),
                chatRepository = chatRepo,
                paymentRequestRepository = FakePaymentReqRepo(),
            )
            vm.setConversationVisible(false)
            chatRepo.messagesFlow.value = listOf(
                Message(
                    id = "m1",
                    conversationId = "alice_bob",
                    senderId = "alice",
                    receiverId = "bob",
                    content = "Hello while screen off",
                    sentAtMillis = 1_000L,
                    expiresAtMillis = 999_999_999L,
                    status = MessageStatus.SENT,
                ),
            )
            advanceUntilIdle()

            assertEquals(listOf(listOf("m1")), chatRepo.deliveredCalls)
            assertTrue(chatRepo.readCalls.isEmpty())

            // Returning to foreground promotes message to READ.
            vm.setConversationVisible(true)
            advanceUntilIdle()

            assertEquals(listOf(listOf("m1")), chatRepo.readCalls)
        }

    @Test
    fun `deleteForMe hides message only for current user`() = runTest {
        val chatRepo = FakeChatRepo("alice_bob")
        val vm = ChatViewModel(
            conversationId = "alice_bob",
            authRepository = FakeAuthRepo("bob"),
            userRepository = FakeUserRepo(),
            chatRepository = chatRepo,
            paymentRequestRepository = FakePaymentReqRepo(),
        )
        chatRepo.messagesFlow.value = listOf(
            Message(
                id = "m1",
                conversationId = "alice_bob",
                senderId = "alice",
                receiverId = "bob",
                content = "Keep for sender, hide for Bob",
                sentAtMillis = 1_000L,
                expiresAtMillis = System.currentTimeMillis() + 86_400_000L,
            ),
        )
        advanceUntilIdle()

        vm.deleteForMe("m1")
        advanceUntilIdle()

        assertEquals(listOf("m1" to "bob"), chatRepo.deletedForMeCalls)
        val bobVisible = (vm.uiState.value as com.connectpay.app.core.common.UiState.Success).data.messages
        assertTrue(bobVisible.isEmpty())
        val aliceVisible = ChatViewModel.filterVisibleMessages(chatRepo.messagesFlow.value, currentUserId = "alice")
        assertEquals(listOf("m1"), aliceVisible.map { it.id })
    }

    @Test
    fun `deleteForEveryone requires active Pro and rejects non-sender or free or expired users`() = runTest {
        val chatRepo = FakeChatRepo("alice_bob")
        val now = System.currentTimeMillis()
        val aliceProfileFlow = MutableStateFlow<UserProfile?>(
            UserProfile(
                uid = "alice",
                username = "Alice",
                email = "alice@example.com",
                subscriptionPlan = "CONNECTPAY_PRO",
                subscriptionStatus = "ACTIVE",
                subscriptionExpiresAtMillis = now + 10L * 86_400_000L,
            ),
        )
        val vmAlice = ChatViewModel(
            conversationId = "alice_bob",
            authRepository = FakeAuthRepo("alice", aliceProfileFlow),
            userRepository = FakeUserRepo(),
            chatRepository = chatRepo,
            paymentRequestRepository = FakePaymentReqRepo(),
        )
        val vmBob = ChatViewModel(
            conversationId = "alice_bob",
            authRepository = FakeAuthRepo(
                "bob",
                MutableStateFlow(
                    UserProfile(
                        uid = "bob",
                        username = "Bob",
                        email = "bob@example.com",
                        subscriptionPlan = "CONNECTPAY_PRO",
                        subscriptionStatus = "ACTIVE",
                        subscriptionExpiresAtMillis = now + 10L * 86_400_000L,
                    ),
                ),
            ),
            userRepository = FakeUserRepo(),
            chatRepository = chatRepo,
            paymentRequestRepository = FakePaymentReqRepo(),
        )
        chatRepo.messagesFlow.value = listOf(
            Message(
                id = "m1",
                conversationId = "alice_bob",
                senderId = "alice",
                receiverId = "bob",
                content = "Sensitive secret",
                sentAtMillis = 1_000L,
                expiresAtMillis = now + 86_400_000L,
            ),
            Message(
                id = "m2",
                conversationId = "alice_bob",
                senderId = "alice",
                receiverId = "bob",
                content = "Second message",
                sentAtMillis = 2_000L,
                expiresAtMillis = now + 86_400_000L,
            ),
        )
        advanceUntilIdle()

        // Bob is NOT the sender and cannot delete Alice's message for everyone.
        vmBob.deleteForEveryone("m1")
        advanceUntilIdle()
        assertTrue(chatRepo.deletedForEveryoneCalls.isEmpty())

        // Alice (active Pro sender) CAN delete m1 for everyone.
        vmAlice.deleteForEveryone("m1")
        advanceUntilIdle()
        assertEquals(listOf("m1" to "alice"), chatRepo.deletedForEveryoneCalls)
        val updated = chatRepo.messagesFlow.value.first { it.id == "m1" }
        assertTrue(updated.deletedForEveryone)
        assertEquals(Message.DELETED_FOR_EVERYONE_PLACEHOLDER, updated.content)
        assertNull(updated.imageUrl)

        // When Alice's Pro expires, she loses access to Delete for Everyone and Clear Chat History,
        // while existing messages and Delete for Me stay intact.
        aliceProfileFlow.value = aliceProfileFlow.value?.copy(
            subscriptionStatus = "EXPIRED",
            subscriptionExpiresAtMillis = now - 60_000L,
        )
        advanceUntilIdle()
        vmAlice.deleteForEveryone("m2")
        vmAlice.clearChatHistory()
        advanceUntilIdle()
        assertEquals(1, chatRepo.deletedForEveryoneCalls.size)
        assertTrue(chatRepo.clearedHistoryCalls.isEmpty())
        assertEquals(2, chatRepo.messagesFlow.value.size)

        // Re-activating Pro enables Clear Chat History cleanly.
        aliceProfileFlow.value = aliceProfileFlow.value?.copy(
            subscriptionStatus = "ACTIVE",
            subscriptionExpiresAtMillis = now + 30L * 86_400_000L,
        )
        advanceUntilIdle()
        vmAlice.clearChatHistory()
        advanceUntilIdle()
        assertEquals(listOf("alice_bob" to "alice"), chatRepo.clearedHistoryCalls)
    }

    private class FakeAuthRepo(
        override val currentUserId: String?,
        private val profileFlow: MutableStateFlow<UserProfile?> = MutableStateFlow(null),
    ) : AuthRepository {
        override val isFirebaseConfigured = true
        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedIn)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> = profileFlow
        override suspend fun register(username: String, email: String, password: String) = Result.success(Unit)
        override suspend fun login(email: String, password: String) = Result.success(Unit)
        override suspend fun logout() = Unit
    }

    private class FakeUserRepo : UserRepository {
        override fun observeRegisteredUsers(excludeUid: String?) = MutableStateFlow(emptyList<UserProfile>())
        override fun observeUser(uid: String) = MutableStateFlow<UserProfile?>(null)
        override suspend fun getUsersByIds(uids: Set<String>) = emptyMap<String, UserProfile>()
        override suspend fun searchUserByExactIdentifier(query: String, excludeUid: String?) =
            Result.success<UserProfile?>(null)
        override suspend fun updateProfile(uid: String, username: String, photoUrl: String?) = Result.success(Unit)
        override suspend fun uploadProfilePhoto(uid: String, imageUri: Uri) = Result.success("")
        override suspend fun syncNotificationPreferences(
            uid: String,
            messageNotificationsEnabled: Boolean,
            groupNotificationsEnabled: Boolean,
            paymentNotificationsEnabled: Boolean,
            requestNotificationsEnabled: Boolean,
            accountNotificationsEnabled: Boolean,
            showMessagePreviewInNotifications: Boolean,
        ) = Result.success(Unit)
    }

    private class FakeChatRepo(cid: String) : ChatRepository {
        val conversationFlow = MutableStateFlow<Conversation?>(
            Conversation(id = cid, participantIds = listOf("alice", "bob")),
        )
        val messagesFlow = MutableStateFlow<List<Message>>(emptyList())
        val deliveredCalls = mutableListOf<List<String>>()
        val readCalls = mutableListOf<List<String>>()
        val deletedForMeCalls = mutableListOf<Pair<String, String>>()
        val deletedForEveryoneCalls = mutableListOf<Pair<String, String>>()
        val clearedHistoryCalls = mutableListOf<Pair<String, String>>()

        override fun observeConversations(userId: String) = MutableStateFlow(emptyList<Conversation>())
        override fun observeConversation(conversationId: String) = conversationFlow
        override fun observeMessages(conversationId: String) = messagesFlow
        override suspend fun getOrCreateConversation(currentUserId: String, otherUserId: String) = Result.success("alice_bob")
        override suspend fun createGroupConversation(title: String, creatorId: String, memberIds: List<String>) =
            Result.success("grp_1")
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
        ): Result<Unit> {
            deliveredCalls += messageIds
            messagesFlow.value = messagesFlow.value.map {
                if (it.id in messageIds && it.status == MessageStatus.SENT) it.copy(status = MessageStatus.DELIVERED) else it
            }
            return Result.success(Unit)
        }

        override suspend fun markMessagesAsRead(
            conversationId: String,
            messageIds: List<String>,
            currentUserId: String,
            isGroup: Boolean,
        ): Result<Unit> {
            readCalls += messageIds
            messagesFlow.value = messagesFlow.value.map {
                if (it.id in messageIds) it.copy(status = MessageStatus.READ) else it
            }
            return Result.success(Unit)
        }

        override suspend fun clearUnreadCount(conversationId: String, currentUserId: String) = Result.success(Unit)
        override suspend fun acknowledgePendingDeliveriesForConversation(conversation: Conversation, currentUserId: String) =
            Result.success(0)

        override suspend fun deleteMessageForMe(
            conversationId: String,
            messageId: String,
            currentUserId: String,
        ): Result<Unit> {
            deletedForMeCalls += messageId to currentUserId
            messagesFlow.value = messagesFlow.value.map {
                if (it.id == messageId) it.copy(deletedFor = it.deletedFor + currentUserId) else it
            }
            return Result.success(Unit)
        }

        override suspend fun deleteMessageForEveryone(
            conversationId: String,
            messageId: String,
            currentUserId: String,
            isGroup: Boolean,
        ): Result<Unit> {
            deletedForEveryoneCalls += messageId to currentUserId
            messagesFlow.value = messagesFlow.value.map {
                if (it.id == messageId) {
                    it.copy(
                        content = Message.DELETED_FOR_EVERYONE_PLACEHOLDER,
                        deletedForEveryone = true,
                        imageUrl = null,
                    )
                } else {
                    it
                }
            }
            return Result.success(Unit)
        }

        override suspend fun clearChatHistoryForMe(
            conversationId: String,
            currentUserId: String,
        ): Result<Int> {
            clearedHistoryCalls += conversationId to currentUserId
            messagesFlow.value = messagesFlow.value.map {
                it.copy(deletedFor = it.deletedFor + currentUserId)
            }
            return Result.success(messagesFlow.value.size)
        }
    }

    private class FakePaymentReqRepo : PaymentRequestRepository {
        override fun observeRequest(requestId: String) = MutableStateFlow<GroupPaymentRequest?>(null)
        override fun observeRequestsForConversation(conversationId: String) =
            MutableStateFlow(emptyList<GroupPaymentRequest>())
        override suspend fun createGroupPaymentRequest(
            conversationId: String,
            description: String,
            mode: RequestMode,
            totalAmountMinor: Long,
            participantIds: List<String>,
        ) = Result.success("req1")
        override suspend fun getPaymentRequestDetails(qrPayloadOrId: String): Result<ScannedPaymentRequestDetails> =
            Result.failure(UnsupportedOperationException())
        override suspend fun payGroupPaymentRequest(requestId: String, amountMinor: Long, idempotencyKey: String) =
            Result.success("tx1")
    }
}
