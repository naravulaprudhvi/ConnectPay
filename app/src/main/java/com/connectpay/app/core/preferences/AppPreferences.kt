package com.connectpay.app.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode(val label: String) {
    SYSTEM("System default"),
    LIGHT("Light"),
    DARK("Dark"),
}

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val messageNotificationsEnabled: Boolean = true,
    val paymentNotificationsEnabled: Boolean = true,
    /** Privacy-safe default: hide message body in push notification previews. */
    val showMessagePreviewInNotifications: Boolean = false,
)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "connectpay_settings")

class AppPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val MESSAGE_NOTIFICATIONS = booleanPreferencesKey("message_notifications")
        val PAYMENT_NOTIFICATIONS = booleanPreferencesKey("payment_notifications")
        val SHOW_MESSAGE_PREVIEW = booleanPreferencesKey("show_message_preview")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        val theme = prefs[Keys.THEME_MODE]?.let { raw ->
            runCatching { ThemeMode.valueOf(raw) }.getOrNull()
        } ?: ThemeMode.SYSTEM

        UserSettings(
            themeMode = theme,
            messageNotificationsEnabled = prefs[Keys.MESSAGE_NOTIFICATIONS] ?: true,
            paymentNotificationsEnabled = prefs[Keys.PAYMENT_NOTIFICATIONS] ?: true,
            showMessagePreviewInNotifications = prefs[Keys.SHOW_MESSAGE_PREVIEW] ?: false,
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setMessageNotificationsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.MESSAGE_NOTIFICATIONS] = enabled }
    }

    suspend fun setPaymentNotificationsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.PAYMENT_NOTIFICATIONS] = enabled }
    }

    suspend fun setShowMessagePreviewInNotifications(show: Boolean) {
        context.settingsDataStore.edit { it[Keys.SHOW_MESSAGE_PREVIEW] = show }
    }
}
