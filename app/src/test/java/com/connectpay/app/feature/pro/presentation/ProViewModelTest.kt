package com.connectpay.app.feature.pro.presentation

import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.pro.data.RenderProRepository
import com.connectpay.app.feature.pro.domain.ProRepository
import com.connectpay.app.feature.pro.domain.model.ProPaymentSession
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionState
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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
class ProViewModelTest {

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
    fun `resolveFromProfile transitions cleanly between FREE, ACTIVE, and EXPIRED`() {
        val now = 1_760_000_000_000L
        val freeState = RenderProRepository.resolveFromProfile(
            UserProfile(uid = "u1", username = "Alice", email = "a@b.com"),
            nowMillis = now,
        )
        assertEquals(ProSubscriptionStatus.FREE, freeState.status)
        assertFalse(freeState.isProActive)

        val activeState = RenderProRepository.resolveFromProfile(
            UserProfile(
                uid = "u1",
                username = "Alice",
                email = "a@b.com",
                subscriptionPlan = "CONNECTPAY_PRO",
                subscriptionStatus = "ACTIVE",
                subscriptionStartedAtMillis = now - 5L * 86_400_000L,
                subscriptionExpiresAtMillis = now + 25L * 86_400_000L,
                lastPaymentId = "pro_1",
            ),
            nowMillis = now,
        )
        assertEquals(ProSubscriptionStatus.ACTIVE, activeState.status)
        assertTrue(activeState.isProActive)
        assertEquals(25, activeState.remainingDays)

        val expiredState = RenderProRepository.resolveFromProfile(
            UserProfile(
                uid = "u1",
                username = "Alice",
                email = "a@b.com",
                subscriptionPlan = "CONNECTPAY_PRO",
                subscriptionStatus = "ACTIVE",
                subscriptionStartedAtMillis = now - 40L * 86_400_000L,
                subscriptionExpiresAtMillis = now - 1_000L,
                lastPaymentId = "pro_1",
            ),
            nowMillis = now,
        )
        assertEquals(ProSubscriptionStatus.EXPIRED, expiredState.status)
        assertFalse(expiredState.isProActive)
        assertEquals("pro_1", expiredState.lastPaymentId)
    }

    @Test
    fun `ProViewModel generates QR, polls completion, and activates Pro state`() = runTest {
        val repo = FakeProRepo()
        val vm = ProViewModel(
            authRepository = FakeAuthRepo("alice"),
            proRepository = repo,
        )
        advanceUntilIdle()

        var data = (vm.uiState.value as UiState.Success).data
        assertEquals(ProSubscriptionStatus.FREE, data.subscription.status)
        assertNull(data.activePaymentSession)

        // User clicks Get Pro -> QR created & polling begins
        vm.generatePaymentQr()
        advanceTimeBy(100L)
        data = (vm.uiState.value as UiState.Success).data
        assertNotNull(data.activePaymentSession)
        assertEquals("PENDING", data.activePaymentSession?.status)

        // Simulate user completing ₹1 demo payment on hosted webpage via Google Lens
        repo.completeActivePayment()
        advanceTimeBy(3_000L)
        data = (vm.uiState.value as UiState.Success).data
        assertTrue(data.subscription.isProActive)
        assertEquals(ProSubscriptionStatus.ACTIVE, data.subscription.status)
        assertNotNull(data.paymentSucceededSession)
        assertEquals("COMPLETED", data.paymentSucceededSession?.status)
    }

    @Test
    fun `ProViewModel surfaces QR expired state when payment expires`() = runTest {
        val repo = FakeProRepo()
        val vm = ProViewModel(
            authRepository = FakeAuthRepo("alice"),
            proRepository = repo,
        )
        advanceUntilIdle()

        vm.generatePaymentQr()
        advanceTimeBy(100L)
        repo.expireActivePayment()
        advanceTimeBy(3_000L)

        val data = (vm.uiState.value as UiState.Success).data
        assertFalse(data.subscription.isProActive)
        assertTrue(data.activePaymentSession?.isQrExpired() == true)
    }

    private class FakeAuthRepo(override val currentUserId: String?) : AuthRepository {
        override val isFirebaseConfigured = true
        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedIn)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> = MutableStateFlow(null)
        override suspend fun register(username: String, email: String, password: String) = Result.success(Unit)
        override suspend fun login(email: String, password: String) = Result.success(Unit)
        override suspend fun logout() = Unit
    }

    private class FakeProRepo : ProRepository {
        private val statusFlow = MutableStateFlow(ProSubscriptionState())
        private var currentSession: ProPaymentSession? = null

        override fun observeProStatus(): Flow<ProSubscriptionState> = statusFlow

        override suspend fun refreshProStatus(): Result<ProSubscriptionState> = Result.success(statusFlow.value)

        override suspend fun createProPayment(): Result<ProPaymentSession> {
            val now = System.currentTimeMillis()
            val created = ProPaymentSession(
                paymentId = "pro_test_12345678",
                paymentUrl = "https://connectpay.onrender.com/pro/pay/pro_test_12345678",
                amountMinor = 100L,
                durationDays = 30,
                status = "PENDING",
                createdAtMillis = now,
                expiresAtMillis = now + 900_000L,
            )
            currentSession = created
            return Result.success(created)
        }

        override suspend fun getPaymentDetails(paymentId: String): Result<ProPaymentSession> =
            Result.success(currentSession ?: ProPaymentSession(paymentId, ""))

        fun completeActivePayment() {
            val now = System.currentTimeMillis()
            val exp = now + 30L * 86_400_000L
            currentSession = currentSession?.copy(
                status = "COMPLETED",
                completedAtMillis = now,
                transactionId = "pro_tx_pro_test_12345678",
                subscriptionExpiresAtMillis = exp,
            )
            statusFlow.value = ProSubscriptionState(
                plan = ProSubscriptionState.PRO_PLAN_ID,
                status = ProSubscriptionStatus.ACTIVE,
                isProActive = true,
                startedAtMillis = now,
                expiresAtMillis = exp,
                remainingDays = 30,
                lastPaymentId = "pro_test_12345678",
            )
        }

        fun expireActivePayment() {
            currentSession = currentSession?.copy(status = "EXPIRED")
        }
    }
}
