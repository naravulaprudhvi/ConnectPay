package com.connectpay.app.feature.notifications.data

import android.util.Log
import com.connectpay.app.ConnectPayApp
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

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
        val container = (application as? ConnectPayApp)?.container ?: run {
            Log.w(TAG, "Skipped FCM message: ConnectPayApp container unavailable")
            return
        }
        val data = message.data
        val hasExplicitType = !data["type"].isNullOrBlank()
        val rawType = (data["type"] ?: "NEW_MESSAGE").uppercase(Locale.US)
        val type = runCatching { NotificationType.valueOf(rawType) }
            .onFailure { Log.w(TAG, "Unknown notification type '$rawType'; defaulting to NEW_MESSAGE") }
            .getOrDefault(NotificationType.NEW_MESSAGE)

        val notificationId = data["notificationId"]?.takeIf { it.isNotBlank() }
            ?: message.messageId?.takeIf { it.isNotBlank() }
            ?: "fcm_${System.currentTimeMillis()}"
        val conversationId = data["conversationId"]
        val requestId = data["requestId"]
        val transactionId = data["transactionId"]

        // Deduplicate across process restarts while keeping alerts active in all app/screen states.
        if (!ActiveChatTracker.markShownIfNew(notificationId, applicationContext)) {
            Log.d(TAG, "Suppressed duplicate notification id=$notificationId")
            return
        }

        // Synchronous read so background/terminated delivery always posts before onMessageReceived returns.
        val settings = container.preferences.getCachedSettingsSync()
        if (hasExplicitType && !NotificationHelper.isTypeEnabled(type, settings)) {
            Log.d(TAG, "Notification suppressed by user preference for type=$type")
            return
        }

        val senderName = data["senderName"] ?: "ConnectPay"
        val title = data["title"] ?: message.notification?.title ?: "ConnectPay"
        val isChat = hasExplicitType &&
            (type == NotificationType.NEW_MESSAGE || type == NotificationType.GROUP_MESSAGE)
        val body = when {
            isChat && !settings.showMessagePreviewInNotifications -> {
                if (type == NotificationType.GROUP_MESSAGE) {
                    val groupTitle = data["groupTitle"] ?: "Group chat"
                    "New message in $groupTitle from $senderName"
                } else {
                    "$senderName sent you a new message"
                }
            }
            else -> data["body"] ?: message.notification?.body ?: "You have a new update"
        }

        NotificationHelper.showNotification(
            context = applicationContext,
            notificationId = notificationId,
            type = type,
            title = title,
            body = body,
            conversationId = conversationId,
            requestId = requestId,
            transactionId = transactionId,
        )
    }

    companion object {
        private const val TAG = "ConnectPayFCM"
        const val EXTRA_NOTIFICATION_TYPE = "extra_notification_type"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        const val EXTRA_REQUEST_ID = "extra_request_id"
        const val EXTRA_TRANSACTION_ID = "extra_transaction_id"
    }
}
