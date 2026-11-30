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
    val groupNotificationsEnabled: Boolean = true,
    val paymentNotificationsEnabled: Boolean = true,
    val requestNotificationsEnabled: Boolean = true,
    val accountNotificationsEnabled: Boolean = true,
    /** Privacy-safe default: hide private message text in notification previews. */
    val showMessagePreviewInNotifications: Boolean = false,
)

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "connectpay_settings")

class AppPreferences(private val context: Context) {

    private val syncMirrorPrefs by lazy {
        context.getSharedPreferences(SYNC_MIRROR_PREFS, Context.MODE_PRIVATE)
    }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val MESSAGE_NOTIFICATIONS = booleanPreferencesKey("message_notifications")
        val GROUP_NOTIFICATIONS = booleanPreferencesKey("group_notifications")
        val PAYMENT_NOTIFICATIONS = booleanPreferencesKey("payment_notifications")
        val REQUEST_NOTIFICATIONS = booleanPreferencesKey("request_notifications")
        val ACCOUNT_NOTIFICATIONS = booleanPreferencesKey("account_notifications")
        val SHOW_MESSAGE_PREVIEW = booleanPreferencesKey("show_message_preview")
    }

    val settingsFlow: Flow<UserSettings> = context.settingsDataStore.data.map { prefs ->
        val theme = prefs[Keys.THEME_MODE]?.let { raw ->
            runCatching { ThemeMode.valueOf(raw) }.getOrNull()
        } ?: ThemeMode.SYSTEM

        val settings = UserSettings(
            themeMode = theme,
            messageNotificationsEnabled = prefs[Keys.MESSAGE_NOTIFICATIONS] ?: true,
            groupNotificationsEnabled = prefs[Keys.GROUP_NOTIFICATIONS] ?: true,
            paymentNotificationsEnabled = prefs[Keys.PAYMENT_NOTIFICATIONS] ?: true,
            requestNotificationsEnabled = prefs[Keys.REQUEST_NOTIFICATIONS] ?: true,
            accountNotificationsEnabled = prefs[Keys.ACCOUNT_NOTIFICATIONS] ?: true,
            showMessagePreviewInNotifications = prefs[Keys.SHOW_MESSAGE_PREVIEW] ?: false,
        )
        mirrorSync(settings)
        settings
    }

    /** Fast synchronous read safe to invoke from background/terminated FCM services. */
    fun getCachedSettingsSync(): UserSettings = UserSettings(
        messageNotificationsEnabled = syncMirrorPrefs.getBoolean("msg", true),
        groupNotificationsEnabled = syncMirrorPrefs.getBoolean("grp", true),
        paymentNotificationsEnabled = syncMirrorPrefs.getBoolean("pay", true),
        requestNotificationsEnabled = syncMirrorPrefs.getBoolean("req", true),
        accountNotificationsEnabled = syncMirrorPrefs.getBoolean("acc", true),
        showMessagePreviewInNotifications = syncMirrorPrefs.getBoolean("preview", false),
    )

    private fun mirrorSync(settings: UserSettings) {
        syncMirrorPrefs.edit()
            .putBoolean("msg", settings.messageNotificationsEnabled)
            .putBoolean("grp", settings.groupNotificationsEnabled)
            .putBoolean("pay", settings.paymentNotificationsEnabled)
            .putBoolean("req", settings.requestNotificationsEnabled)
            .putBoolean("acc", settings.accountNotificationsEnabled)
            .putBoolean("preview", settings.showMessagePreviewInNotifications)
            .apply()
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setMessageNotificationsEnabled(enabled: Boolean) {
        syncMirrorPrefs.edit().putBoolean("msg", enabled).apply()
        context.settingsDataStore.edit { it[Keys.MESSAGE_NOTIFICATIONS] = enabled }
    }

    suspend fun setGroupNotificationsEnabled(enabled: Boolean) {
        syncMirrorPrefs.edit().putBoolean("grp", enabled).apply()
        context.settingsDataStore.edit { it[Keys.GROUP_NOTIFICATIONS] = enabled }
    }

    suspend fun setPaymentNotificationsEnabled(enabled: Boolean) {
        syncMirrorPrefs.edit().putBoolean("pay", enabled).apply()
        context.settingsDataStore.edit { it[Keys.PAYMENT_NOTIFICATIONS] = enabled }
    }

    suspend fun setRequestNotificationsEnabled(enabled: Boolean) {
        syncMirrorPrefs.edit().putBoolean("req", enabled).apply()
        context.settingsDataStore.edit { it[Keys.REQUEST_NOTIFICATIONS] = enabled }
    }

    suspend fun setAccountNotificationsEnabled(enabled: Boolean) {
        syncMirrorPrefs.edit().putBoolean("acc", enabled).apply()
        context.settingsDataStore.edit { it[Keys.ACCOUNT_NOTIFICATIONS] = enabled }
    }

    suspend fun setShowMessagePreviewInNotifications(show: Boolean) {
        syncMirrorPrefs.edit().putBoolean("preview", show).apply()
        context.settingsDataStore.edit { it[Keys.SHOW_MESSAGE_PREVIEW] = show }
    }

    fun hasPromptedNotificationPermission(): Boolean =
        syncMirrorPrefs.getBoolean(KEY_NOTIF_PERM_PROMPTED, false)

    fun markNotificationPermissionPrompted() {
        syncMirrorPrefs.edit().putBoolean(KEY_NOTIF_PERM_PROMPTED, true).apply()
    }

    private companion object {
        const val SYNC_MIRROR_PREFS = "connectpay_settings_sync_mirror"
        const val KEY_NOTIF_PERM_PROMPTED = "notif_perm_prompted"
    }
}
