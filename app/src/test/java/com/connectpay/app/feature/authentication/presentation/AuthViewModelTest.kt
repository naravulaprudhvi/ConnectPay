package com.connectpay.app.feature.authentication.presentation

import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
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
class AuthViewModelTest {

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
    fun `login validates email and password before calling repository`() {
        val repo = FakeAuthRepository()
        val vm = AuthViewModel(repo)
        var succeeded = false

        vm.login("invalid-email", "", onSuccess = { succeeded = true })

        assertFalse(succeeded)
        assertNotNull(vm.uiState.value.emailError)
        assertNotNull(vm.uiState.value.passwordError)
        assertEquals(0, repo.loginCalls)
    }

    @Test
    fun `register validates confirm password mismatch`() {
        val repo = FakeAuthRepository()
        val vm = AuthViewModel(repo)

        vm.register("Alice", "alice@example.com", "secret123", "different", onSuccess = {})

        assertNotNull(vm.uiState.value.confirmPasswordError)
        assertEquals(0, repo.registerCalls)
    }

    @Test
    fun `register succeeds and invokes callback`() = runTest {
        val repo = FakeAuthRepository()
        val vm = AuthViewModel(repo)
        var succeeded = false

        vm.register("Alice", "alice@example.com", "secret123", "secret123", onSuccess = { succeeded = true })
        advanceUntilIdle()

        assertTrue(succeeded)
        assertEquals(1, repo.registerCalls)
        assertNull(vm.uiState.value.errorMessage)
    }

    private class FakeAuthRepository : AuthRepository {
        override val isFirebaseConfigured: Boolean = true
        override val currentUserId: String? = null
        var loginCalls = 0
        var registerCalls = 0

        override fun observeSessionState(): Flow<SessionState> = MutableStateFlow(SessionState.SignedOut)
        override fun observeCurrentUserProfile(): Flow<UserProfile?> = MutableStateFlow(null)

        override suspend fun register(username: String, email: String, password: String): Result<Unit> {
            registerCalls++
            return Result.success(Unit)
        }

        override suspend fun login(email: String, password: String): Result<Unit> {
            loginCalls++
            return Result.success(Unit)
        }

        override suspend fun logout() = Unit
    }
}
