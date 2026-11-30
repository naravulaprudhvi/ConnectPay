package com.connectpay.app.feature.notifications.data

import androidx.annotation.Keep
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension

/**
 * Intercepts OneSignal push notifications in foreground, background, and killed states
 * before OneSignal renders them, ensuring:
 * - Case A suppression when the user is viewing that exact chat,
 * - Cross-provider deduplication with FCM via [ActiveChatTracker],
 * - Delivery acknowledgment (`DELIVERED`) on receipt, and
 * - Consistent WhatsApp-style grouped notifications via [NotificationHelper].
 */
@Keep
class OneSignalNotificationExtension : INotificationServiceExtension {

    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        val notification = event.notification
        val additionalData = notification.additionalData ?: return

        val dataMap = mutableMapOf<String, String>()
        val keys = additionalData.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = additionalData.optString(key, "").trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                dataMap[key] = value
            }
        }
        if (dataMap.isEmpty()) return

        // Always take over ConnectPay typed notifications so FCM & OneSignal share one deduped pipeline.
        event.preventDefault()
        IncomingPushHandler.handle(
            context = event.context.applicationContext,
            data = dataMap,
            fallbackMessageId = notification.notificationId,
            fallbackTitle = notification.title,
            fallbackBody = notification.body,
        )
    }
}
