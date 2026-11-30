package com.connectpay.app.feature.notifications.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager

/**
 * Versioned high-importance notification channels.
 * Android does not allow increasing an existing channel's importance programmatically,
 * so `_v2` channel IDs ensure fresh HIGH importance with sound and vibration.
 */
object NotificationChannels {
    const val MESSAGES = "connectpay_messages_v2"
    const val GROUP_MESSAGES = "connectpay_group_messages_v2"
    const val PAYMENTS = "connectpay_payments_v2"
    const val PAYMENT_REQUESTS = "connectpay_requests_v2"
    const val SOCIAL = "connectpay_social_v2"
    const val ACCOUNT = "connectpay_account_v2"

    val allChannelIds = listOf(MESSAGES, GROUP_MESSAGES, PAYMENTS, PAYMENT_REQUESTS, SOCIAL, ACCOUNT)

    fun create(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        // Remove legacy v1 channels if present so user settings stay uncluttered.
        manager.deleteNotificationChannel("messages")
        manager.deleteNotificationChannel("payments")

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val vibration = longArrayOf(0L, 200L, 120L, 200L)

        fun highChannel(id: String, name: String, desc: String): NotificationChannel =
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
                description = desc
                enableLights(true)
                enableVibration(true)
                vibrationPattern = vibration
                setSound(soundUri, audioAttrs)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

        manager.createNotificationChannels(
            listOf(
                highChannel(MESSAGES, "Private Messages", "Direct 1:1 chat message alerts"),
                highChannel(GROUP_MESSAGES, "Group Messages", "Group conversation message alerts"),
                highChannel(PAYMENTS, "Payments & Transfers", "Money received, sent, and failed transfer alerts"),
                highChannel(PAYMENT_REQUESTS, "Group Payment Requests", "QR payment requests, contributions, and expirations"),
                highChannel(SOCIAL, "Friend Requests & Contacts", "Friend requests and contact acceptance alerts"),
                highChannel(ACCOUNT, "Account Activity", "Demo wallet credit and security notices"),
            ),
        )
    }
}
