package com.connectpay.app.feature.authentication.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AuthUiState(
    val isLoading: Boolean = false,
    val usernameError: String? = null,
    val emailError: String? = null,
    val passwordError: String? = null,
    val confirmPasswordError: String? = null,
    val errorMessage: String? = null,
)

class AuthViewModel(private val repository: AuthRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    val sessionState: StateFlow<SessionState> = repository.observeSessionState()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = currentSession(),
        )

    fun currentSession(): SessionState = when {
        !repository.isFirebaseConfigured -> SessionState.FirebaseNotConfigured
        repository.currentUserId != null -> SessionState.SignedIn
        else -> SessionState.SignedOut
    }

    fun login(email: String, password: String, onSuccess: () -> Unit) {
        val cleanEmail = email.trim()
        val emailErr = if (!EMAIL_REGEX.matches(cleanEmail)) "Enter a valid email address." else null
        val passwordErr = if (password.isEmpty()) "Enter your password." else null

        if (emailErr != null || passwordErr != null) {
            _uiState.value = AuthUiState(emailError = emailErr, passwordError = passwordErr)
            return
        }
        submit(onSuccess) { repository.login(cleanEmail, password) }
    }

    fun register(
        username: String,
        email: String,
        password: String,
        confirmPassword: String,
        onSuccess: () -> Unit,
    ) {
        val cleanName = username.trim()
        val cleanEmail = email.trim()
        val usernameErr = when {
            cleanName.length !in 3..30 -> "Username must be 3-30 characters."
            !USERNAME_REGEX.matches(cleanName) -> "Use letters, numbers, spaces, dots or underscores."
            else -> null
        }
        val emailErr = if (!EMAIL_REGEX.matches(cleanEmail)) "Enter a valid email address." else null
        val passwordErr = if (password.length < 6) "Password must be at least 6 characters." else null
        val confirmErr = if (confirmPassword != password) "Passwords do not match." else null

        if (usernameErr != null || emailErr != null || passwordErr != null || confirmErr != null) {
            _uiState.value = AuthUiState(
                usernameError = usernameErr,
                emailError = emailErr,
                passwordError = passwordErr,
                confirmPasswordError = confirmErr,
            )
            return
        }
        submit(onSuccess) { repository.register(cleanName, cleanEmail, password) }
    }

    fun logout(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            repository.logout()
            onComplete()
        }
    }

    fun clearErrors() {
        val cur = _uiState.value
        if (cur.errorMessage != null || cur.usernameError != null || cur.emailError != null ||
            cur.passwordError != null || cur.confirmPasswordError != null
        ) {
            _uiState.value = AuthUiState(isLoading = cur.isLoading)
        }
    }

    private fun submit(onSuccess: () -> Unit, action: suspend () -> Result<Unit>) {
        if (!repository.isFirebaseConfigured) {
            _uiState.value = AuthUiState(
                errorMessage = "Firebase is not configured. Add google-services.json first.",
            )
            return
        }
        viewModelScope.launch {
            _uiState.value = AuthUiState(isLoading = true)
            action().fold(
                onSuccess = {
                    _uiState.value = AuthUiState()
                    onSuccess()
                },
                onFailure = { e ->
                    _uiState.value = AuthUiState(
                        errorMessage = e.message ?: e.localizedMessage ?: "Something went wrong. Please try again.",
                    )
                },
            )
        }
    }

    companion object {
        private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
        private val USERNAME_REGEX = Regex("^[A-Za-z0-9 ._'-]{3,30}$")

        fun factory(repository: AuthRepository) = viewModelFactory {
            initializer { AuthViewModel(repository) }
        }
    }
}
