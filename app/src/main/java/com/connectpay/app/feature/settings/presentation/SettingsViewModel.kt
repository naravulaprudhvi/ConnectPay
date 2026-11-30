package com.connectpay.app.feature.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.preferences.AppPreferences
import com.connectpay.app.core.preferences.ThemeMode
import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.home.domain.UserRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val preferences: AppPreferences,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
) : ViewModel() {

    val settings: StateFlow<UserSettings> = preferences.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserSettings(),
        )

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferences.setThemeMode(mode) }
    }

    fun setMessageNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setMessageNotificationsEnabled(enabled)
            syncCurrentSettingsToFirestore()
        }
    }

    fun setGroupNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setGroupNotificationsEnabled(enabled)
            syncCurrentSettingsToFirestore()
        }
    }

    fun setPaymentNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setPaymentNotificationsEnabled(enabled)
            syncCurrentSettingsToFirestore()
        }
    }

    fun setRequestNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setRequestNotificationsEnabled(enabled)
            syncCurrentSettingsToFirestore()
        }
    }

    fun setAccountNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setAccountNotificationsEnabled(enabled)
            syncCurrentSettingsToFirestore()
        }
    }

    fun setShowMessagePreview(show: Boolean) {
        viewModelScope.launch {
            preferences.setShowMessagePreviewInNotifications(show)
            syncCurrentSettingsToFirestore()
        }
    }

    private suspend fun syncCurrentSettingsToFirestore() {
        val uid = authRepository.currentUserId ?: return
        val current = preferences.settingsFlow.first()
        userRepository.syncNotificationPreferences(
            uid = uid,
            messageNotificationsEnabled = current.messageNotificationsEnabled,
            groupNotificationsEnabled = current.groupNotificationsEnabled,
            paymentNotificationsEnabled = current.paymentNotificationsEnabled,
            requestNotificationsEnabled = current.requestNotificationsEnabled,
            accountNotificationsEnabled = current.accountNotificationsEnabled,
            showMessagePreviewInNotifications = current.showMessagePreviewInNotifications,
        )
    }

    companion object {
        fun factory(
            preferences: AppPreferences,
            authRepository: AuthRepository,
            userRepository: UserRepository,
        ) = viewModelFactory {
            initializer { SettingsViewModel(preferences, authRepository, userRepository) }
        }
    }
}
