package com.connectpay.app.feature.notifications.data

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.connectpay.app.ConnectPayApp
import com.connectpay.app.MainActivity
import com.connectpay.app.R
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ConnectPayMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        val container = (application as? ConnectPayApp)?.container ?: return
        val uid = container.authRepository.currentUserId ?: return
        serviceScope.launch {
            runCatching { container.fcmTokenManager.saveToken(uid, token) }
                .onFailure { Log.w(TAG, "Failed to upload refreshed FCM token") }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val container = (application as? ConnectPayApp)?.container ?: return
        val data = message.data
        val type = data["type"] ?: "NEW_MESSAGE"
        val notificationId = data["notificationId"] ?: message.messageId ?: return

        val conversationId = data["conversationId"]
        val currentUid = container.authRepository.currentUserId

        // Mark incoming chat message as delivered immediately when push arrives.
        if (type == "NEW_MESSAGE" && !conversationId.isNullOrBlank() && currentUid != null) {
            serviceScope.launch {
                container.chatRepository.markConversationDelivered(conversationId, currentUid)
            }
        }

        // Suppress chat banner if the user is actively viewing this exact conversation.
        if (type == "NEW_MESSAGE" && !conversationId.isNullOrBlank() &&
            ActiveChatTracker.activeConversationId == conversationId
        ) {
            return
        }

        if (!ActiveChatTracker.markShownIfNew(notificationId)) {
            return
        }

        serviceScope.launch {
            val settings = container.preferences.settingsFlow.first()
            val isPayment = type == "MONEY_RECEIVED" || type == "PAYMENT_SENT" || type == "PAYMENT_FAILED"
            if (isPayment && !settings.paymentNotificationsEnabled) return@launch
            if (!isPayment && !settings.messageNotificationsEnabled) return@launch

            val senderName = data["senderName"] ?: "ConnectPay"
            val title = data["title"] ?: message.notification?.title ?: "ConnectPay"
            val body = when {
                !isPayment && !settings.showMessagePreviewInNotifications ->
                    "$senderName sent you a new message"
                else -> data["body"] ?: message.notification?.body ?: "You have a new update"
            }

            val channelId = if (isPayment) NotificationChannels.PAYMENTS else NotificationChannels.MESSAGES
            showNotification(
                notificationId = notificationId,
                channelId = channelId,
                title = title,
                body = body,
                type = type,
                conversationId = conversationId,
            )
        }
    }

    private fun showNotification(
        notificationId: String,
        channelId: String,
        title: String,
        body: String,
        type: String,
        conversationId: String?,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_NOTIFICATION_TYPE, type)
            if (!conversationId.isNullOrBlank()) {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
            }
        }
        val requestCode = notificationId.hashCode()
        val pendingIntent = PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(this).notify(requestCode, notification)
    }

    companion object {
        private const val TAG = "ConnectPayFCM"
        const val EXTRA_NOTIFICATION_TYPE = "extra_notification_type"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
    }
}
