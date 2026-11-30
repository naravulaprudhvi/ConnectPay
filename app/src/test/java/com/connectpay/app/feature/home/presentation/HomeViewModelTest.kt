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
import com.connectpay.app.feature.home.domain.model.HomeDashboard
import com.connectpay.app.feature.notifications.domain.NotificationRepository
import com.connectpay.app.feature.notifications.domain.model.AppNotification
import com.connectpay.app.feature.transactions.domain.TransactionRepository
import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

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
    fun `when ensureWallet fails and wallet is null, HomeViewModel surfaces walletInitError and never fakes balance`() =
        runTest {
            val vm = HomeViewModel(
                authRepository = FakeAuthRepo("alice"),
                userRepository = FakeUserRepo(),
                chatRepository = FakeChatRepo(),
                walletRepository = FakeWalletRepo(Result.failure(IllegalStateException("NOT_FOUND"))),
                transactionRepository = FakeTxRepo(),
                notificationRepository = FakeNotifRepo(),
            )
            advanceUntilIdle()

            val state = vm.uiState.value
            assertTrue(state is UiState.Success)
            val data = (state as UiState.Success<HomeDashboard>).data
            assertNull(data.wallet)
            assertNotNull(data.walletInitError)
            assertTrue(data.walletInitError!!.contains("NOTIFICATION_BACKEND_URL"))
        }

    @Test
    fun `ensureWallet provisions initial 10000 demo wallet exactly once and preserves balance on retry`() =
        runTest {
            val walletFlow = MutableStateFlow<Wallet?>(null)
            var ensureCalls = 0
            val walletRepo = object : WalletRepository {
                override fun observeWallet(userId: String) = walletFlow
                override suspend fun ensureWallet(): Result<Unit> {
                    ensureCalls += 1
                    if (walletFlow.value == null) {
                        walletFlow.value = Wallet(
                            userId = "alice",
                            balanceMinor = 1_000_000L,
                            currencyCode = "INR",
                            initialDemoCredited = true,
                            demoMode = true,
                        )
                    }
                    return Result.success(Unit)
                }
                override suspend fun transfer(receiverId: String, amountMinor: Long, idempotencyKey: String) =
                    Result.success("tx1")
            }

            val vm = HomeViewModel(
                authRepository = FakeAuthRepo("alice"),
                userRepository = FakeUserRepo(),
                chatRepository = FakeChatRepo(),
                walletRepository = walletRepo,
                transactionRepository = FakeTxRepo(),
                notificationRepository = FakeNotifRepo(),
            )
            advanceUntilIdle()

            val firstData = (vm.uiState.value as UiState.Success<HomeDashboard>).data
            assertEquals(1_000_000L, firstData.wallet?.balanceMinor)
            assertNull(firstData.walletInitError)

            vm.retryWalletInitialization()
            advanceUntilIdle()
            val retryData = (vm.uiState.value as UiState.Success<HomeDashboard>).data
            assertEquals(1_000_000L, retryData.wallet?.balanceMinor)
            assertEquals(2, ensureCalls)
        }

    private class FakeAuthRepo(override val currentUserId: String?) : AuthRepository {
        override val isFirebaseConfigured: Boolean = true
        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedIn)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> =
            MutableStateFlow(UserProfile("alice", "Alice", "alice@example.com"))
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

    private class FakeChatRepo : ChatRepository {
        override fun observeConversations(userId: String) = MutableStateFlow(emptyList<Conversation>())
        override fun observeConversation(conversationId: String) = MutableStateFlow<Conversation?>(null)
        override fun observeMessages(conversationId: String) = MutableStateFlow(emptyList<Message>())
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
        override suspend fun clearUnreadCount(
            conversationId: String,
            currentUserId: String,
        ) = Result.success(Unit)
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

    private class FakeWalletRepo(private val ensureResult: Result<Unit>) : WalletRepository {
        override fun observeWallet(userId: String) = MutableStateFlow<Wallet?>(null)
        override suspend fun ensureWallet() = ensureResult
        override suspend fun transfer(receiverId: String, amountMinor: Long, idempotencyKey: String) =
            Result.success("tx1")
    }

    private class FakeTxRepo : TransactionRepository {
        override fun observeTransactions(userId: String) = MutableStateFlow(emptyList<WalletTransaction>())
    }

    private class FakeNotifRepo : NotificationRepository {
        override fun observeNotifications(userId: String) = MutableStateFlow(emptyList<AppNotification>())
        override suspend fun markAsRead(notificationId: String) = Result.success(Unit)
        override suspend fun markAllAsRead(userId: String) = Result.success(Unit)
    }
}
