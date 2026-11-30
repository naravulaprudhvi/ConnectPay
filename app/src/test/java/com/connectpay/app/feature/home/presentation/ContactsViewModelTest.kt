package com.connectpay.app.feature.home.presentation

import android.net.Uri
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.notifications.data.FirestoreNotificationRepository
import com.connectpay.app.feature.notifications.domain.model.NotificationType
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsViewModelTest {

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
    fun `newly registered users do not appear in contacts without an existing conversation`() = runTest {
        val users = listOf(
            UserProfile(uid = "alice", username = "Alice", email = "alice@secret.com"),
            UserProfile(uid = "bob", username = "Bob", email = "bob@secret.com"),
            UserProfile(uid = "newbie", username = "NewUser", email = "newbie@secret.com"),
        )
        val conversations = listOf(
            Conversation(id = "alice_bob", participantIds = listOf("alice", "bob")),
        )
        val vm = ContactsViewModel(
            authRepository = FakeAuthRepo("alice"),
            userRepository = FakeUserRepo(users),
            chatRepository = FakeChatRepo(conversations),
        )
        advanceUntilIdle()

        val state = (vm.uiState.value as UiState.Success).data
        assertEquals(listOf("bob"), state.users.map { it.uid })
        assertEquals("", state.users.single().email)
    }

    @Test
    fun `searchExactUser requires exact identifier and redacts private email`() = runTest {
        val users = listOf(
            UserProfile(uid = "alice", username = "Alice", email = "alice@secret.com"),
            UserProfile(uid = "charlie", username = "CharliePay", email = "charlie@secret.com"),
        )
        val vm = ContactsViewModel(
            authRepository = FakeAuthRepo("alice"),
            userRepository = FakeUserRepo(users),
            chatRepository = FakeChatRepo(emptyList()),
        )
        advanceUntilIdle()

        // Partial match must NOT discover the user.
        vm.updateQuery("Charlie")
        vm.searchExactUser()
        advanceUntilIdle()
        var data = (vm.uiState.value as UiState.Success).data
        assertNull(data.exactSearchMatch)
        assertTrue(data.searchNotFound)

        // Exact email discovers the user while scrubbing email from the displayed profile.
        vm.updateQuery("CHARLIE@SECRET.COM")
        vm.searchExactUser()
        advanceUntilIdle()
        data = (vm.uiState.value as UiState.Success).data
        assertNotNull(data.exactSearchMatch)
        assertEquals("charlie", data.exactSearchMatch?.uid)
        assertEquals("CharliePay", data.exactSearchMatch?.username)
        assertEquals("", data.exactSearchMatch?.email)
        assertFalse(data.searchNotFound)
    }

    @Test
    fun `two-account search, start 1-to-1 chat without contacts, prevent duplicates, and map backend error cleanly`() =
        runTest {
            val alice = UserProfile(uid = "uid_alice", username = "Alice", email = "alice@test.com")
            val bob = UserProfile(uid = "uid_bob", username = "BobPay", email = "bob@test.com")
            val sharedConversations = MutableStateFlow<List<Conversation>>(emptyList())

            val chatRepoA = FakeChatRepoWithState(sharedConversations)
            val aliceVm = ContactsViewModel(
                authRepository = FakeAuthRepo(alice.uid),
                userRepository = FakeUserRepo(listOf(alice, bob)),
                chatRepository = chatRepoA,
            )
            advanceUntilIdle()

            // Before any chat exists, Bob is NOT in Alice's contact list.
            assertTrue((aliceVm.uiState.value as UiState.Success).data.users.isEmpty())

            // Alice searches Bob by exact username, sees sanitized public profile, and opens 1:1 chat directly.
            aliceVm.updateQuery("BobPay")
            aliceVm.searchExactUser()
            advanceUntilIdle()
            val match = (aliceVm.uiState.value as UiState.Success).data.exactSearchMatch
            assertNotNull(match)
            assertEquals("uid_bob", match?.uid)
            assertEquals("", match?.email)

            var openedCidByAlice = ""
            aliceVm.openChatWith(match!!) { openedCidByAlice = it }
            advanceUntilIdle()
            assertEquals("uid_alice_uid_bob", openedCidByAlice)

            // Bob opening chat with Alice resolves the SAME canonical conversation ID (no duplicate thread).
            val bobVm = ContactsViewModel(
                authRepository = FakeAuthRepo(bob.uid),
                userRepository = FakeUserRepo(listOf(alice, bob)),
                chatRepository = FakeChatRepoWithState(sharedConversations),
            )
            advanceUntilIdle()
            var openedCidByBob = ""
            bobVm.openChatWith(alice.copy(email = "")) { openedCidByBob = it }
            advanceUntilIdle()
            assertEquals(openedCidByAlice, openedCidByBob)
            assertEquals(1, sharedConversations.value.size)

            // Account A sends a message; Account B receives and replies in real time in the shared conversation.
            val sharedMessages = MutableStateFlow<List<Message>>(emptyList())
            val liveChatRepoA = FakeChatRepoWithState(sharedConversations, sharedMessages, senderOverride = alice.uid)
            val liveChatRepoB = FakeChatRepoWithState(sharedConversations, sharedMessages, senderOverride = bob.uid)
            liveChatRepoA.sendMessage(openedCidByAlice, bob.uid, "Hey Bob, coffee later?", null, false)
            assertEquals(1, sharedMessages.value.size)
            assertEquals("Hey Bob, coffee later?", sharedMessages.value.last().content)
            assertEquals(1, sharedConversations.value.single().unreadCountFor(bob.uid))

            liveChatRepoB.sendMessage(openedCidByBob, alice.uid, "Sure Alice, 5 PM works!", null, false)
            assertEquals(2, sharedMessages.value.size)
            assertEquals("Sure Alice, 5 PM works!", sharedMessages.value.last().content)
            assertEquals(1, sharedConversations.value.single().unreadCountFor(alice.uid))

            // Search failure maps cryptic NOT_FOUND into actionable backend configuration error.
            val failingVm = ContactsViewModel(
                authRepository = FakeAuthRepo(alice.uid),
                userRepository = FailingSearchUserRepo(),
                chatRepository = FakeChatRepo(emptyList()),
            )
            advanceUntilIdle()
            failingVm.updateQuery("BobPay")
            failingVm.searchExactUser()
            advanceUntilIdle()
            val errMsg = (failingVm.uiState.value as UiState.Success).data.searchError
            assertNotNull(errMsg)
            assertTrue(errMsg!!.contains("NOTIFICATION_BACKEND_URL"))
        }

    @Test
    fun `notifications repository excludes individual chat types from in-app feed`() {
        assertFalse(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.NEW_MESSAGE))
        assertFalse(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.GROUP_MESSAGE))
        assertTrue(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.MONEY_RECEIVED))
        assertTrue(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.PAYMENT_SENT))
        assertTrue(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.PAYMENT_REQUEST_CREATED))
        assertTrue(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.PAYMENT_REQUEST_PAID))
        assertTrue(FirestoreNotificationRepository.isFeedEligibleType(NotificationType.ACCOUNT_ACTIVITY))
    }

    private class FakeAuthRepo(override val currentUserId: String?) : AuthRepository {
        override val isFirebaseConfigured = true
        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedIn)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> = MutableStateFlow(null)
        override suspend fun register(username: String, email: String, password: String) = Result.success(Unit)
        override suspend fun login(email: String, password: String) = Result.success(Unit)
        override suspend fun logout() = Unit
    }

    private class FakeUserRepo(private val directory: List<UserProfile>) : UserRepository {
        override fun observeRegisteredUsers(excludeUid: String?) = MutableStateFlow(directory)
        override fun observeUser(uid: String) = MutableStateFlow<UserProfile?>(null)
        override suspend fun getUsersByIds(uids: Set<String>) =
            directory.filter { it.uid in uids }.associateBy { it.uid }

        override suspend fun searchUserByExactIdentifier(query: String, excludeUid: String?): Result<UserProfile?> {
            val clean = query.trim().lowercase()
            return Result.success(
                directory.firstOrNull {
                    it.uid != excludeUid &&
                        (it.username.lowercase() == clean || it.email.lowercase() == clean)
                }?.copy(email = ""),
            )
        }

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

    private class FakeChatRepo(conversations: List<Conversation>) : ChatRepository {
        private val flow = MutableStateFlow(conversations)
        override fun observeConversations(userId: String) = flow
        override fun observeConversation(conversationId: String) = MutableStateFlow<Conversation?>(null)
        override fun observeMessages(conversationId: String) = MutableStateFlow<List<Message>>(emptyList())
        override suspend fun getOrCreateConversation(currentUserId: String, otherUserId: String) = Result.success("a_b")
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
        ) = Result.success(0)
        override suspend fun deleteMessageForMe(conversationId: String, messageId: String, currentUserId: String) =
            Result.success(Unit)
        override suspend fun deleteMessageForEveryone(
            conversationId: String,
            messageId: String,
            currentUserId: String,
            isGroup: Boolean,
        ) = Result.success(Unit)
    }

    private class FakeChatRepoWithState(
        private val flow: MutableStateFlow<List<Conversation>>,
        private val messagesFlow: MutableStateFlow<List<Message>> = MutableStateFlow(emptyList()),
        private val senderOverride: String = "uid_alice",
    ) : ChatRepository {
        override fun observeConversations(userId: String) = flow
        override fun observeConversation(conversationId: String) = MutableStateFlow(flow.value.firstOrNull { it.id == conversationId })
        override fun observeMessages(conversationId: String) = messagesFlow
        override suspend fun getOrCreateConversation(currentUserId: String, otherUserId: String): Result<String> {
            val participants = listOf(currentUserId, otherUserId).sorted()
            val cid = "${participants[0]}_${participants[1]}"
            if (flow.value.none { it.id == cid }) {
                flow.value = flow.value + Conversation(
                    id = cid,
                    participantIds = participants,
                    unreadCounts = participants.associateWith { 0 },
                )
            }
            return Result.success(cid)
        }
        override suspend fun createGroupConversation(title: String, creatorId: String, memberIds: List<String>) =
            Result.success("grp_1")
        override suspend fun sendMessage(
            conversationId: String,
            receiverId: String,
            content: String,
            imageUri: Uri?,
            isGroup: Boolean,
        ): Result<Unit> {
            val msg = Message(
                id = "msg_${messagesFlow.value.size + 1}",
                conversationId = conversationId,
                senderId = senderOverride,
                receiverId = receiverId,
                content = content,
                sentAtMillis = System.currentTimeMillis(),
                expiresAtMillis = System.currentTimeMillis() + 86_400_000L,
            )
            messagesFlow.value = messagesFlow.value + msg
            flow.value = flow.value.map { conv ->
                if (conv.id != conversationId) {
                    conv
                } else {
                    val updatedUnread = conv.unreadCounts.toMutableMap().apply {
                        if (receiverId.isNotBlank()) {
                            this[receiverId] = (this[receiverId] ?: 0) + 1
                        }
                    }
                    conv.copy(
                        lastMessagePreview = content,
                        lastMessageSenderId = senderOverride,
                        unreadCounts = updatedUnread,
                    )
                }
            }
            return Result.success(Unit)
        }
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
        ) = Result.success(0)
        override suspend fun deleteMessageForMe(conversationId: String, messageId: String, currentUserId: String) =
            Result.success(Unit)
        override suspend fun deleteMessageForEveryone(
            conversationId: String,
            messageId: String,
            currentUserId: String,
            isGroup: Boolean,
        ) = Result.success(Unit)
    }

    private class FailingSearchUserRepo : UserRepository {
        override fun observeRegisteredUsers(excludeUid: String?) = MutableStateFlow(emptyList<UserProfile>())
        override fun observeUser(uid: String) = MutableStateFlow<UserProfile?>(null)
        override suspend fun getUsersByIds(uids: Set<String>) = emptyMap<String, UserProfile>()
        override suspend fun searchUserByExactIdentifier(query: String, excludeUid: String?) =
            Result.failure<UserProfile?>(IllegalStateException("NOT_FOUND"))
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
}
