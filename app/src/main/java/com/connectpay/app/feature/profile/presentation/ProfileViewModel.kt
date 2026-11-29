package com.connectpay.app.feature.profile.presentation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.home.domain.UserRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ProfileUiData(
    val profile: UserProfile? = null,
    val isUpdating: Boolean = false,
    val feedbackMessage: String? = null,
    val isError: Boolean = false,
    val isPreviewMode: Boolean = false,
)

class ProfileViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
) : ViewModel() {

    private val isUpdating = MutableStateFlow(false)
    private val feedback = MutableStateFlow<Pair<String, Boolean>?>(null)

    private val _uiState = MutableStateFlow<UiState<ProfileUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<ProfileUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadProfile()
    }

    fun retry() = loadProfile()

    fun clearFeedback() {
        feedback.value = null
    }

    fun updateUsername(newUsername: String) {
        val clean = newUsername.trim()
        if (clean.length !in 3..30) {
            feedback.value = "Username must be 3-30 characters." to true
            return
        }
        val currentProfile = (_uiState.value as? UiState.Success)?.data?.profile ?: return
        viewModelScope.launch {
            isUpdating.value = true
            userRepository.updateProfile(currentProfile.uid, clean, currentProfile.photoUrl).fold(
                onSuccess = {
                    isUpdating.value = false
                    feedback.value = "Profile updated." to false
                },
                onFailure = { e ->
                    isUpdating.value = false
                    feedback.value = (e.localizedMessage ?: "Failed to update profile.") to true
                },
            )
        }
    }

    fun updatePhoto(imageUri: Uri) {
        val currentProfile = (_uiState.value as? UiState.Success)?.data?.profile ?: return
        viewModelScope.launch {
            isUpdating.value = true
            userRepository.uploadProfilePhoto(currentProfile.uid, imageUri).fold(
                onSuccess = {
                    isUpdating.value = false
                    feedback.value = "Profile photo updated." to false
                },
                onFailure = { e ->
                    isUpdating.value = false
                    feedback.value = (e.localizedMessage ?: "Failed to upload photo.") to true
                },
            )
        }
    }

    private fun loadProfile() {
        observeJob?.cancel()
        if (!authRepository.isFirebaseConfigured) {
            _uiState.value = UiState.Success(
                ProfileUiData(
                    profile = UserProfile("preview", "Preview User", "preview@connectpay.app"),
                    isPreviewMode = true,
                ),
            )
            return
        }

        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            combine(
                authRepository.observeCurrentUserProfile(),
                isUpdating,
                feedback,
            ) { profile, updating, fb ->
                ProfileUiData(
                    profile = profile,
                    isUpdating = updating,
                    feedbackMessage = fb?.first,
                    isError = fb?.second == true,
                )
            }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load profile.")
                }
                .collect { data ->
                    _uiState.value = UiState.Success(data)
                }
        }
    }

    companion object {
        fun factory(
            authRepository: AuthRepository,
            userRepository: UserRepository,
        ) = viewModelFactory {
            initializer { ProfileViewModel(authRepository, userRepository) }
        }
    }
}
