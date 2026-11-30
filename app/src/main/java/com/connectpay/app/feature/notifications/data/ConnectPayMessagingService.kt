package com.connectpay.app.feature.notifications.data

import android.os.PowerManager
import android.util.Log
import com.connectpay.app.ConnectPayApp
import com.connectpay.app.core.preferences.UserSettings
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Intercepts high-priority FCM data-only payloads in foreground, background, and killed states
 * and synchronously triggers local Android notifications using a bounded partial wake lock.
 */
class ConnectPayMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val container = (application as? ConnectPayApp)?.container ?: return
        val uid = container.authRepository.currentUserId ?: return
        serviceScope.launch {
            runCatching { container.fcmTokenManager.saveToken(uid, token) }
                .onFailure { Log.w(TAG, "Failed to upload refreshed FCM token: ${it.message}") }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val wakeLock = acquireBoundedWakeLock()
        try {
            val container = (application as? ConnectPayApp)?.container
            val settings: UserSettings = container?.preferences?.getCachedSettingsSync() ?: UserSettings()
            val data = message.data

            val parsed = FcmDataPayloadParser.parse(
                data = data,
                settings = settings,
                fallbackMessageId = message.messageId,
                fallbackTitle = message.notification?.title,
                fallbackBody = message.notification?.body,
            ) ?: run {
                Log.d(TAG, "Skipped FCM payload (empty or disabled by user notification preference)")
                return
            }

            // Deduplicate across process restarts while keeping alerts active in all app/screen states.
            if (!ActiveChatTracker.markShownIfNew(parsed.notificationId, applicationContext)) {
                Log.d(TAG, "Suppressed duplicate notification id=${parsed.notificationId}")
                return
            }

            NotificationHelper.showNotification(
                context = applicationContext,
                notificationId = parsed.notificationId,
                type = parsed.type,
                title = parsed.title,
                body = parsed.body,
                conversationId = parsed.conversationId,
                requestId = parsed.requestId,
                transactionId = parsed.transactionId,
                channelIdOverride = parsed.channelId,
            )
        } finally {
            if (wakeLock?.isHeld == true) {
                runCatching { wakeLock.release() }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireBoundedWakeLock(): PowerManager.WakeLock? = runCatching {
        val pm = getSystemService(PowerManager::class.java) ?: return@runCatching null
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
            acquire(WAKE_LOCK_TIMEOUT_MS)
        }
    }.onFailure { err ->
        Log.w(TAG, "Unable to acquire bounded wake lock: ${err.message}")
    }.getOrNull()

    companion object {
        private const val TAG = "ConnectPayFCM"
        private const val WAKE_LOCK_TAG = "ConnectPay:FCMBackgroundDelivery"
        private const val WAKE_LOCK_TIMEOUT_MS = 10_000L
        const val EXTRA_NOTIFICATION_TYPE = "extra_notification_type"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        const val EXTRA_REQUEST_ID = "extra_request_id"
        const val EXTRA_TRANSACTION_ID = "extra_transaction_id"
    }
}
