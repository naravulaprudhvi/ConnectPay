package com.connectpay.app.feature.notifications.data

import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import java.util.Locale

internal data class ParsedNotificationPayload(
    val notificationId: String,
    val type: NotificationType,
    val hasExplicitType: Boolean,
    val title: String,
    val body: String,
    val channelId: String,
    val conversationId: String?,
    val requestId: String?,
    val transactionId: String?,
)

/**
 * Parses high-priority FCM `data` payloads into local notification parameters
 * while honoring user notification preferences and privacy-safe preview masking.
 */
internal object FcmDataPayloadParser {

    fun parse(
        data: Map<String, String>,
        settings: UserSettings,
        fallbackMessageId: String? = null,
        fallbackTitle: String? = null,
        fallbackBody: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): ParsedNotificationPayload? {
        if (data.isEmpty() && fallbackTitle.isNullOrBlank() && fallbackBody.isNullOrBlank()) {
            return null
        }

        val rawType = data["type"]?.trim().orEmpty()
        val hasExplicitType = rawType.isNotEmpty()
        val type = if (hasExplicitType) {
            runCatching { NotificationType.valueOf(rawType.uppercase(Locale.US)) }
                .getOrDefault(NotificationType.NEW_MESSAGE)
        } else {
            NotificationType.NEW_MESSAGE
        }

        if (hasExplicitType && !NotificationHelper.isTypeEnabled(type, settings)) {
            return null
        }

        val notificationId = data["notificationId"]?.takeIf { it.isNotBlank() }
            ?: fallbackMessageId?.takeIf { it.isNotBlank() }
            ?: "fcm_$nowMillis"

        val senderName = data["senderName"]?.takeIf { it.isNotBlank() } ?: "ConnectPay"
        val title = data["title"]?.takeIf { it.isNotBlank() }
            ?: fallbackTitle?.takeIf { it.isNotBlank() }
            ?: senderName

        val rawBody = data["body"]?.takeIf { it.isNotBlank() }
            ?: fallbackBody?.takeIf { it.isNotBlank() }
            ?: "You have a new update"

        val isChat = hasExplicitType &&
            (type == NotificationType.NEW_MESSAGE || type == NotificationType.GROUP_MESSAGE)
        val body = if (isChat && !settings.showMessagePreviewInNotifications) {
            if (type == NotificationType.GROUP_MESSAGE) {
                val groupTitle = data["groupTitle"]?.takeIf { it.isNotBlank() } ?: "Group chat"
                "New message in $groupTitle from $senderName"
            } else {
                "$senderName sent you a new message"
            }
        } else {
            rawBody
        }

        val channelId = data["channelId"]
            ?.takeIf { it in NotificationChannels.allChannelIds }
            ?: NotificationHelper.channelFor(type)

        return ParsedNotificationPayload(
            notificationId = notificationId,
            type = type,
            hasExplicitType = hasExplicitType,
            title = title,
            body = body,
            channelId = channelId,
            conversationId = data["conversationId"]?.takeIf { it.isNotBlank() },
            requestId = data["requestId"]?.takeIf { it.isNotBlank() },
            transactionId = data["transactionId"]?.takeIf { it.isNotBlank() },
        )
    }
}
