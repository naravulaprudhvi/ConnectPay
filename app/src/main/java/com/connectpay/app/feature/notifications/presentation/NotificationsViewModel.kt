package com.connectpay.app.feature.notifications.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.notifications.domain.NotificationRepository
import com.connectpay.app.feature.notifications.domain.model.AppNotification
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class NotificationsViewModel(
    private val authRepository: AuthRepository,
    private val notificationRepository: NotificationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<UiState<List<AppNotification>>>(UiState.Loading)
    val uiState: StateFlow<UiState<List<AppNotification>>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadNotifications()
    }

    fun retry() = loadNotifications()

    fun markAsRead(notificationId: String) {
        viewModelScope.launch {
            notificationRepository.markAsRead(notificationId)
        }
    }

    fun markAllAsRead() {
        val uid = authRepository.currentUserId ?: return
        viewModelScope.launch {
            notificationRepository.markAllAsRead(uid)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadNotifications() {
        observeJob?.cancel()
        if (!authRepository.isFirebaseConfigured) {
            _uiState.value = UiState.Success(emptyList())
            return
        }
        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            authRepository.observeSessionState()
                .flatMapLatest { session ->
                    val uid = authRepository.currentUserId
                    if (session != SessionState.SignedIn || uid == null) {
                        flowOf(emptyList())
                    } else {
                        notificationRepository.observeNotifications(uid)
                    }
                }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load notifications.")
                }
                .collect { items ->
                    _uiState.value = UiState.Success(items)
                }
        }
    }

    companion object {
        fun factory(
            authRepository: AuthRepository,
            notificationRepository: NotificationRepository,
        ) = viewModelFactory {
            initializer {
                NotificationsViewModel(authRepository, notificationRepository)
            }
        }
    }
}
