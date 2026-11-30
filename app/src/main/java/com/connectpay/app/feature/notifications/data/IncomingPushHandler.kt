package com.connectpay.app.feature.notifications.data

import android.content.Context
import android.util.Log
import com.connectpay.app.ConnectPayApp
import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Unified handler shared by FCM ([ConnectPayMessagingService]) and OneSignal
 * ([OneSignalNotificationExtension]) to:
 * 1. Acknowledge message delivery (`DELIVERED`) on the recipient's device,
 * 2. Suppress banners when the user is actively viewing that exact conversation (Case A),
 * 3. Deduplicate across FCM + OneSignal + process restarts, and
 * 4. Post grouped WhatsApp-style local notifications.
 */
internal object IncomingPushHandler {

    private const val TAG = "ConnectPayPush"
    private const val DELIVERY_ACK_TIMEOUT_MS = 3_500L

    fun handle(
        context: Context,
        data: Map<String, String>,
        fallbackMessageId: String? = null,
        fallbackTitle: String? = null,
        fallbackBody: String? = null,
    ): Boolean {
        val appContext = context.applicationContext
        val container = (appContext as? ConnectPayApp)?.container
        val currentUid = container?.authRepository?.currentUserId
        val settings: UserSettings = container?.preferences?.getCachedSettingsSync() ?: UserSettings()

        // Parse with all notifications temporarily enabled so we can still acknowledge delivery
        // even if the user muted pop-up alerts for that category.
        val rawParsed = FcmDataPayloadParser.parse(
            data = data,
            settings = UserSettings(
                messageNotificationsEnabled = true,
                groupNotificationsEnabled = true,
                paymentNotificationsEnabled = true,
                requestNotificationsEnabled = true,
                accountNotificationsEnabled = true,
                showMessagePreviewInNotifications = settings.showMessagePreviewInNotifications,
            ),
            fallbackMessageId = fallbackMessageId,
            fallbackTitle = fallbackTitle,
            fallbackBody = fallbackBody,
        ) ?: run {
            Log.d(TAG, "Skipped empty push payload")
            return false
        }

        // Do not show account/chat pushes when signed out or meant for another signed-in account.
        if (container != null && container.firebase.isConfigured && currentUid.isNullOrBlank()) {
            Log.d(TAG, "Suppressed push while signed out id=${rawParsed.notificationId}")
            return false
        }
        if (!rawParsed.recipientUid.isNullOrBlank() &&
            !currentUid.isNullOrBlank() &&
            rawParsed.recipientUid != currentUid
        ) {
            Log.d(TAG, "Suppressed cross-account notification id=${rawParsed.notificationId}")
            return false
        }

        val isChat = rawParsed.type == NotificationType.NEW_MESSAGE ||
            rawParsed.type == NotificationType.GROUP_MESSAGE

        // Never notify a user about their own chat message.
        if (isChat && !currentUid.isNullOrBlank() && rawParsed.senderId == currentUid) {
            Log.d(TAG, "Suppressed self-notification id=${rawParsed.notificationId}")
            return false
        }

        // Mark message as DELIVERED on the recipient's device (even while backgrounded/screen off).
        if (isChat &&
            container != null &&
            !currentUid.isNullOrBlank() &&
            !rawParsed.conversationId.isNullOrBlank() &&
            !rawParsed.messageId.isNullOrBlank()
        ) {
            runBlocking {
                withTimeoutOrNull(DELIVERY_ACK_TIMEOUT_MS) {
                    container.chatRepository.markMessagesAsDelivered(
                        conversationId = rawParsed.conversationId,
                        messageIds = listOf(rawParsed.messageId),
                        currentUserId = currentUid,
                        isGroup = rawParsed.type == NotificationType.GROUP_MESSAGE,
                    )
                }
            }
        }

        // Case A: User is currently viewing this exact conversation in the foreground (and screen unlocked).
        if (isChat && ActiveChatTracker.isConversationVisible(rawParsed.conversationId, appContext)) {
            ActiveChatTracker.markShownIfNew(rawParsed.notificationId, appContext)
            Log.d(TAG, "Suppressed banner for active visible chat ${rawParsed.conversationId}")
            return false
        }

        // Honor user notification category toggles.
        if (rawParsed.hasExplicitType && !NotificationHelper.isTypeEnabled(rawParsed.type, settings)) {
            Log.d(TAG, "Notification suppressed by user preference for type=${rawParsed.type}")
            return false
        }

        // Deduplicate across FCM + OneSignal + process restarts.
        if (!ActiveChatTracker.markShownIfNew(rawParsed.notificationId, appContext)) {
            Log.d(TAG, "Suppressed duplicate notification id=${rawParsed.notificationId}")
            return false
        }

        return NotificationHelper.showNotification(
            context = appContext,
            notificationId = rawParsed.notificationId,
            type = rawParsed.type,
            title = rawParsed.title,
            body = rawParsed.body,
            conversationId = rawParsed.conversationId,
            requestId = rawParsed.requestId,
            transactionId = rawParsed.transactionId,
            channelIdOverride = rawParsed.channelId,
            senderName = rawParsed.senderName,
            groupTitle = rawParsed.groupTitle,
            unreadCountHint = rawParsed.unreadCount,
        )
    }
}
