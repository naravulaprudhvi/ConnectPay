package com.connectpay.app.feature.wallet.presentation

import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.home.domain.UserRepository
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SendMoneyViewModelTest {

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
    fun `requestConfirmation rejects insufficient balance`() = runTest {
        val vm = SendMoneyViewModel(
            preselectedReceiverId = "bob",
            authRepository = FakeAuthRepo("alice"),
            userRepository = FakeUserRepo(listOf(UserProfile("bob", "Bob", "bob@example.com"))),
            walletRepository = FakeWalletRepo(balanceMinor = 5_000L),
        )
        advanceUntilIdle()

        vm.updateAmount("100.00")
        vm.requestConfirmation()

        assertNotNull(vm.uiState.value.amountError)
        assertFalse(vm.uiState.value.showConfirmDialog)
    }

    @Test
    fun `confirmTransfer reuses idempotency key on retry and succeeds`() = runTest {
        val walletRepo = FakeWalletRepo(balanceMinor = 100_000L, shouldFailFirst = true)
        val vm = SendMoneyViewModel(
            preselectedReceiverId = "bob",
            authRepository = FakeAuthRepo("alice"),
            userRepository = FakeUserRepo(listOf(UserProfile("bob", "Bob", "bob@example.com"))),
            walletRepository = walletRepo,
        )
        advanceUntilIdle()

        vm.updateAmount("25.00")
        val initialKey = vm.uiState.value.idempotencyKey
        vm.requestConfirmation()
        assertTrue(vm.uiState.value.showConfirmDialog)

        vm.confirmTransfer()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.submitError)
        assertEquals(initialKey, vm.uiState.value.idempotencyKey)

        vm.confirmTransfer()
        advanceUntilIdle()
        assertEquals("tx-123", vm.uiState.value.receipt?.transactionId)
        assertEquals(listOf(initialKey, initialKey), walletRepo.recordedKeys)
    }

    @Test
    fun `searchRecipientExact finds matching user and hides email`() = runTest {
        val vm = SendMoneyViewModel(
            preselectedReceiverId = null,
            authRepository = FakeAuthRepo("alice"),
            userRepository = FakeUserRepo(listOf(UserProfile("bob", "BobPay", "bob@example.com"))),
            walletRepository = FakeWalletRepo(balanceMinor = 50_000L),
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.contacts.isEmpty())

        vm.updateRecipientQuery("bob@example.com")
        vm.searchRecipientExact()
        advanceUntilIdle()

        assertEquals("bob", vm.uiState.value.selectedRecipient?.uid)
        assertEquals("BobPay", vm.uiState.value.selectedRecipient?.username)
        assertEquals("", vm.uiState.value.selectedRecipient?.email)
    }

    private class FakeAuthRepo(override val currentUserId: String?) : AuthRepository {
        override val isFirebaseConfigured: Boolean = true
        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedIn)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> = MutableStateFlow(null)
        override suspend fun register(username: String, email: String, password: String) = Result.success(Unit)
        override suspend fun login(email: String, password: String) = Result.success(Unit)
        override suspend fun logout() = Unit
    }

    private class FakeUserRepo(private val users: List<UserProfile>) : UserRepository {
        private val flow = MutableStateFlow(users)
        override fun observeRegisteredUsers(excludeUid: String?): Flow<List<UserProfile>> = flow
        override fun observeUser(uid: String): Flow<UserProfile?> = MutableStateFlow(null)
        override suspend fun getUsersByIds(uids: Set<String>): Map<String, UserProfile> =
            users.filter { it.uid in uids }.associateBy { it.uid }
        override suspend fun searchUserByExactIdentifier(query: String, excludeUid: String?): Result<UserProfile?> {
            val clean = query.trim().lowercase()
            return Result.success(
                users.firstOrNull {
                    it.uid != excludeUid &&
                        (it.username.lowercase() == clean || it.email.lowercase() == clean)
                }?.copy(email = ""),
            )
        }
        override suspend fun updateProfile(uid: String, username: String, photoUrl: String?) = Result.success(Unit)
        override suspend fun uploadProfilePhoto(uid: String, imageUri: android.net.Uri) = Result.success("")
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

    private class FakeWalletRepo(
        balanceMinor: Long,
        private val shouldFailFirst: Boolean = false,
    ) : WalletRepository {
        private val walletFlow = MutableStateFlow<Wallet?>(Wallet("alice", balanceMinor))
        val recordedKeys = mutableListOf<String>()

        override fun observeWallet(userId: String): Flow<Wallet?> = walletFlow
        override suspend fun ensureWallet(): Result<Unit> = Result.success(Unit)

        override suspend fun transfer(receiverId: String, amountMinor: Long, idempotencyKey: String): Result<String> {
            recordedKeys += idempotencyKey
            if (shouldFailFirst && recordedKeys.size == 1) {
                return Result.failure(IllegalStateException("Temporary network error"))
            }
            return Result.success("tx-123")
        }
    }
}
