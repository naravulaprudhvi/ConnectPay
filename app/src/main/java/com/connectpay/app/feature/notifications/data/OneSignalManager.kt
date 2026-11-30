package com.connectpay.app.feature.notifications.data

import android.content.Context
import android.util.Log
import com.connectpay.app.BuildConfig
import com.connectpay.app.core.preferences.AppPreferences
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import com.connectpay.app.navigation.NotificationDeepLink
import com.onesignal.OneSignal
import com.onesignal.debug.LogLevel
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener
import com.onesignal.notifications.INotificationLifecycleListener
import com.onesignal.notifications.INotificationWillDisplayEvent
import com.onesignal.notifications.IPermissionObserver
import com.onesignal.user.subscriptions.IPushSubscriptionObserver
import com.onesignal.user.subscriptions.PushSubscriptionChangedState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class OneSignalStatus(
    val isConfigured: Boolean = false,
    val isInitialized: Boolean = false,
    val permissionGranted: Boolean = false,
    val isPushOptedIn: Boolean = false,
    val subscriptionIdPrefix: String? = null,
    val boundUserId: String? = null,
)

/**
 * Coordinates OneSignal SDK v5 initialization, user identity binding (`external_id`),
 * subscription opt-in controls, foreground preference filtering, and click deep-linking.
 *
 * Safe no-op when [BuildConfig.ONESIGNAL_APP_ID] is blank or a placeholder.
 */
class OneSignalManager(
    private val preferences: AppPreferences,
    private val appId: String = BuildConfig.ONESIGNAL_APP_ID,
) {
    private val initialized = AtomicBoolean(false)
    @Volatile
    private var appContext: Context? = null

    private val _status = MutableStateFlow(
        OneSignalStatus(isConfigured = isValidAppId(appId)),
    )
    val status: StateFlow<OneSignalStatus> = _status.asStateFlow()

    private val _clickDeepLinks = MutableSharedFlow<NotificationDeepLink>(
        replay = 1,
        extraBufferCapacity = 4,
    )
    val clickDeepLinks: SharedFlow<NotificationDeepLink> = _clickDeepLinks.asSharedFlow()

    val isConfigured: Boolean
        get() = isValidAppId(appId)

    private val clickListener = object : INotificationClickListener {
        override fun onClick(event: INotificationClickEvent) {
            val deepLink = NotificationDeepLinkParser.fromOneSignalPayload(
                additionalData = event.notification.additionalData,
                launchUrl = event.notification.launchURL,
            ) ?: return
            _clickDeepLinks.tryEmit(deepLink)
        }
    }

    private val lifecycleListener = object : INotificationLifecycleListener {
        override fun onWillDisplay(event: INotificationWillDisplayEvent) {
            val additionalData = event.notification.additionalData
            val boundUid = _status.value.boundUserId
            val targetUid = additionalData
                ?.optString("recipientUid", "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (!targetUid.isNullOrBlank() && !boundUid.isNullOrBlank() && targetUid != boundUid) {
                event.preventDefault()
                Log.d(TAG, "Suppressed foreground OneSignal notification for another user")
                return
            }
            val conversationId = additionalData
                ?.optString("conversationId", "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (ActiveChatTracker.isConversationVisible(conversationId, appContext)) {
                event.preventDefault()
                Log.d(TAG, "Suppressed foreground OneSignal notification for visible chat $conversationId")
                return
            }
            val rawType = additionalData
                ?.optString("type", "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val type = rawType?.let {
                runCatching { NotificationType.valueOf(it.uppercase(Locale.US)) }.getOrNull()
            }

            if ((type == NotificationType.NEW_MESSAGE || type == NotificationType.GROUP_MESSAGE) &&
                !boundUid.isNullOrBlank()
            ) {
                val senderId = additionalData
                    ?.optString("senderId", "")
                    ?.trim()
                    ?.ifEmpty { additionalData.optString("relatedUserId", "").trim() }
                if (!senderId.isNullOrBlank() && senderId == boundUid) {
                    event.preventDefault()
                    Log.d(TAG, "Suppressed foreground OneSignal self-notification")
                    return
                }
            }

            if (type != null) {
                val settings = preferences.getCachedSettingsSync()
                if (!NotificationHelper.isTypeEnabled(type, settings)) {
                    event.preventDefault()
                    Log.d(TAG, "Suppressed foreground OneSignal notification for disabled type=$type")
                    return
                }
            }

            val notificationId = additionalData
                ?.optString("notificationId", "")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (notificationId != null && !ActiveChatTracker.markShownIfNew(notificationId, appContext)) {
                event.preventDefault()
                Log.d(TAG, "Suppressed duplicate foreground OneSignal notification id=$notificationId")
            }
        }
    }

    private val permissionObserver = object : IPermissionObserver {
        override fun onNotificationPermissionChange(permission: Boolean) {
            refreshStatusSnapshot()
        }
    }

    private val subscriptionObserver = object : IPushSubscriptionObserver {
        override fun onPushSubscriptionChange(state: PushSubscriptionChangedState) {
            refreshStatusSnapshot()
        }
    }

    fun initialize(context: Context) {
        if (!isConfigured) {
            Log.i(TAG, "OneSignal skipped: ONESIGNAL_APP_ID is not configured yet")
            return
        }
        if (!initialized.compareAndSet(false, true)) {
            return
        }

        runCatching {
            appContext = context.applicationContext
            OneSignal.Debug.logLevel = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.WARN
            OneSignal.initWithContext(context.applicationContext, appId.trim())
            OneSignal.Notifications.addClickListener(clickListener)
            OneSignal.Notifications.addForegroundLifecycleListener(lifecycleListener)
            OneSignal.Notifications.addPermissionObserver(permissionObserver)
            OneSignal.User.pushSubscription.addObserver(subscriptionObserver)
            refreshStatusSnapshot()
            Log.i(TAG, "OneSignal initialized successfully")
        }.onFailure { err ->
            initialized.set(false)
            Log.w(TAG, "OneSignal initialization failed safely: ${err.message}")
        }
    }

    fun bindAuthenticatedUser(uid: String) {
        if (!initialized.get() || uid.isBlank()) return
        runCatching {
            OneSignal.login(uid)
            _status.value = _status.value.copy(boundUserId = uid)
            refreshStatusSnapshot()
            Log.i(TAG, "Bound OneSignal external_id for authenticated user")
        }.onFailure { err ->
            Log.w(TAG, "Failed binding OneSignal user: ${err.message}")
        }
    }

    fun unbindUser() {
        if (!initialized.get()) return
        runCatching {
            OneSignal.logout()
            _status.value = _status.value.copy(boundUserId = null)
            refreshStatusSnapshot()
            Log.i(TAG, "Cleared OneSignal user association on sign-out")
        }.onFailure { err ->
            Log.w(TAG, "Failed clearing OneSignal user: ${err.message}")
        }
    }

    suspend fun requestNotificationPermission(fallbackToSettings: Boolean = true): Boolean {
        if (!initialized.get()) return false
        return runCatching {
            val granted = OneSignal.Notifications.requestPermission(fallbackToSettings)
            refreshStatusSnapshot()
            granted
        }.getOrDefault(false)
    }

    fun setPushSubscriptionOptIn(optIn: Boolean) {
        if (!initialized.get()) return
        runCatching {
            if (optIn) {
                OneSignal.User.pushSubscription.optIn()
            } else {
                OneSignal.User.pushSubscription.optOut()
            }
            refreshStatusSnapshot()
        }.onFailure { err ->
            Log.w(TAG, "Failed updating OneSignal push opt-in=$optIn: ${err.message}")
        }
    }

    fun onOsPermissionGranted() {
        if (!initialized.get()) return
        runCatching {
            OneSignal.User.pushSubscription.optIn()
            refreshStatusSnapshot()
        }.onFailure { err ->
            Log.w(TAG, "Failed syncing OneSignal permission opt-in: ${err.message}")
        }
    }

    fun refreshStatus() {
        refreshStatusSnapshot()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun consumePendingClickDeepLink() {
        _clickDeepLinks.resetReplayCache()
    }

    private fun refreshStatusSnapshot() {
        if (!initialized.get()) return
        runCatching {
            val sub = OneSignal.User.pushSubscription
            val subId = sub.id.takeIf { it.isNotBlank() }
            _status.value = _status.value.copy(
                isConfigured = true,
                isInitialized = true,
                permissionGranted = OneSignal.Notifications.permission,
                isPushOptedIn = sub.optedIn,
                subscriptionIdPrefix = subId?.take(8)?.let { "$it..." },
            )
        }
    }

    companion object {
        private const val TAG = "ConnectPayOneSignal"
        private val UUID_REGEX =
            Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        internal fun isValidAppId(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            if (trimmed.contains("YOUR_", ignoreCase = true) ||
                trimmed.contains("PLACEHOLDER", ignoreCase = true)
            ) {
                return false
            }
            return UUID_REGEX.matches(trimmed)
        }
    }
}
