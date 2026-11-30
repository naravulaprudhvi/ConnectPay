package com.connectpay.app.feature.notifications.data

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.connectpay.app.MainActivity
import com.connectpay.app.R
import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.domain.model.NotificationType

/**
 * Builds and posts high-importance Android notifications with proper channels,
 * sound/vibration defaults, privacy-safe previews, and deep-link navigation extras.
 */
object NotificationHelper {

    private const val TAG = "ConnectPayNotif"
    private const val BRAND_NAVY = 0xFF0F294A.toInt()

    fun isTypeEnabled(type: NotificationType, settings: UserSettings): Boolean = when (type) {
        NotificationType.NEW_MESSAGE -> settings.messageNotificationsEnabled
        NotificationType.GROUP_MESSAGE -> settings.groupNotificationsEnabled
        NotificationType.MONEY_RECEIVED,
        NotificationType.PAYMENT_SENT,
        NotificationType.PAYMENT_FAILED,
        -> settings.paymentNotificationsEnabled
        NotificationType.PAYMENT_REQUEST_CREATED,
        NotificationType.PAYMENT_REQUEST_PAID,
        NotificationType.PAYMENT_REQUEST_EXPIRED,
        -> settings.requestNotificationsEnabled
        NotificationType.FRIEND_REQUEST,
        NotificationType.FRIEND_REQUEST_ACCEPTED,
        NotificationType.ACCOUNT_ACTIVITY,
        -> settings.accountNotificationsEnabled
    }

    fun channelFor(type: NotificationType): String = when (type) {
        NotificationType.NEW_MESSAGE -> NotificationChannels.MESSAGES
        NotificationType.GROUP_MESSAGE -> NotificationChannels.GROUP_MESSAGES
        NotificationType.MONEY_RECEIVED,
        NotificationType.PAYMENT_SENT,
        NotificationType.PAYMENT_FAILED,
        -> NotificationChannels.PAYMENTS
        NotificationType.PAYMENT_REQUEST_CREATED,
        NotificationType.PAYMENT_REQUEST_PAID,
        NotificationType.PAYMENT_REQUEST_EXPIRED,
        -> NotificationChannels.PAYMENT_REQUESTS
        NotificationType.FRIEND_REQUEST,
        NotificationType.FRIEND_REQUEST_ACCEPTED,
        -> NotificationChannels.SOCIAL
        NotificationType.ACCOUNT_ACTIVITY -> NotificationChannels.ACCOUNT
    }

    fun categoryFor(type: NotificationType): String = when (type) {
        NotificationType.NEW_MESSAGE, NotificationType.GROUP_MESSAGE -> NotificationCompat.CATEGORY_MESSAGE
        NotificationType.MONEY_RECEIVED,
        NotificationType.PAYMENT_SENT,
        NotificationType.PAYMENT_FAILED,
        NotificationType.PAYMENT_REQUEST_CREATED,
        NotificationType.PAYMENT_REQUEST_PAID,
        NotificationType.PAYMENT_REQUEST_EXPIRED,
        -> NotificationCompat.CATEGORY_EVENT
        NotificationType.FRIEND_REQUEST,
        NotificationType.FRIEND_REQUEST_ACCEPTED,
        -> NotificationCompat.CATEGORY_SOCIAL
        NotificationType.ACCOUNT_ACTIVITY -> NotificationCompat.CATEGORY_STATUS
    }

    fun showNotification(
        context: Context,
        notificationId: String,
        type: NotificationType,
        title: String,
        body: String,
        conversationId: String? = null,
        requestId: String? = null,
        transactionId: String? = null,
        channelIdOverride: String? = null,
    ): Boolean {
        NotificationChannels.create(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Notification suppressed: POST_NOTIFICATIONS permission not granted")
            return false
        }

        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) {
            Log.w(TAG, "Notification suppressed: app notifications disabled in Android settings")
            return false
        }

        val channelId = channelIdOverride
            ?.takeIf { it in NotificationChannels.allChannelIds }
            ?: channelFor(type)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ConnectPayMessagingService.EXTRA_NOTIFICATION_TYPE, type.name)
            if (!conversationId.isNullOrBlank()) {
                putExtra(ConnectPayMessagingService.EXTRA_CONVERSATION_ID, conversationId)
            }
            if (!requestId.isNullOrBlank()) {
                putExtra(ConnectPayMessagingService.EXTRA_REQUEST_ID, requestId)
            }
            if (!transactionId.isNullOrBlank()) {
                putExtra(ConnectPayMessagingService.EXTRA_TRANSACTION_ID, transactionId)
            }
        }

        val requestCode = notificationId.hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(BRAND_NAVY)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(categoryFor(type))
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0L, 200L, 120L, 200L))
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val isChat = type == NotificationType.NEW_MESSAGE || type == NotificationType.GROUP_MESSAGE
        val notifyTag = if (isChat && !conversationId.isNullOrBlank()) {
            "chat_$conversationId".take(64)
        } else {
            notificationId
        }
        val notifyId = if (isChat && !conversationId.isNullOrBlank()) {
            conversationId.hashCode()
        } else {
            requestCode
        }

        return try {
            manager.notify(notifyTag, notifyId, notification)
            Log.i(TAG, "Posted notification id=$notificationId tag=$notifyTag type=$type channel=$channelId")
            true
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException posting notification", se)
            false
        }
    }
}
