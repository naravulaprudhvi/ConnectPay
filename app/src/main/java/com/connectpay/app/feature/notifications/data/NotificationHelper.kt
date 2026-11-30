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
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.connectpay.app.MainActivity
import com.connectpay.app.R
import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.domain.model.NotificationType

/**
 * Builds and posts high-importance Android notifications with proper channels,
 * WhatsApp-style per-conversation MessagingStyle grouping, launcher badge numbers,
 * privacy-safe previews, and deep-link navigation extras.
 */
object NotificationHelper {

    private const val TAG = "ConnectPayNotif"
    private const val BRAND_NAVY = 0xFF0F294A.toInt()
    private const val CHAT_GROUP_KEY = "connectpay_chats"
    private const val CHAT_SUMMARY_TAG = "connectpay_chats_summary"
    private const val CHAT_SUMMARY_ID = 0x43504353 // "CPCS"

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
        senderName: String? = null,
        groupTitle: String? = null,
        unreadCountHint: Int? = null,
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
        val isChat = (type == NotificationType.NEW_MESSAGE || type == NotificationType.GROUP_MESSAGE) &&
            !conversationId.isNullOrBlank()

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(BRAND_NAVY)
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

        val notifyTag: String
        val notifyId: Int

        if (isChat) {
            val chatCid = conversationId!!
            val isGroup = type == NotificationType.GROUP_MESSAGE
            val resolvedSender = senderName?.takeIf { it.isNotBlank() } ?: title
            val conversationTitle = if (isGroup) {
                groupTitle?.takeIf { it.isNotBlank() } ?: title
            } else {
                resolvedSender
            }
            val snapshot = ActiveChatTracker.recordChatNotificationLine(
                context = context,
                conversationId = chatCid,
                conversationTitle = conversationTitle,
                isGroup = isGroup,
                senderName = resolvedSender,
                body = body,
                reportedUnreadCount = unreadCountHint,
            )

            val me = Person.Builder().setName("You").build()
            val messagingStyle = NotificationCompat.MessagingStyle(me)
                .setGroupConversation(isGroup)
            if (isGroup) {
                messagingStyle.conversationTitle = if (snapshot.unreadCount > 1) {
                    "${snapshot.conversationTitle} (${snapshot.unreadCount} new)"
                } else {
                    snapshot.conversationTitle
                }
            } else if (snapshot.unreadCount > 1) {
                messagingStyle.conversationTitle = "${snapshot.conversationTitle} (${snapshot.unreadCount} new)"
            }

            for (line in snapshot.lines) {
                val senderPerson = Person.Builder().setName(line.senderName).build()
                messagingStyle.addMessage(line.body, line.timestampMillis, senderPerson)
            }

            val displayTitle = if (snapshot.unreadCount > 1) {
                "${snapshot.conversationTitle} (${snapshot.unreadCount} new messages)"
            } else {
                title
            }

            val dismissIntent = Intent(context, NotificationDismissedReceiver::class.java).apply {
                putExtra(NotificationDismissedReceiver.EXTRA_CONVERSATION_ID, chatCid)
            }
            val deletePendingIntent = PendingIntent.getBroadcast(
                context,
                chatCid.hashCode(),
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            builder
                .setContentTitle(displayTitle)
                .setContentText(body)
                .setStyle(messagingStyle)
                .setNumber(snapshot.unreadCount)
                .setGroup(CHAT_GROUP_KEY)
                .setDeleteIntent(deletePendingIntent)

            notifyTag = "chat_$chatCid".take(64)
            notifyId = chatCid.hashCode()
        } else {
            builder
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            notifyTag = notificationId
            notifyId = requestCode
        }

        return try {
            manager.notify(notifyTag, notifyId, builder.build())
            if (isChat) {
                syncChatGroupSummary(context)
            }
            Log.i(TAG, "Posted notification id=$notificationId tag=$notifyTag type=$type channel=$channelId")
            true
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException posting notification", se)
            false
        }
    }

    /**
     * Cancels active notifications for [conversationId] and refreshes/clears the group summary
     * when the user opens that conversation.
     */
    fun cancelConversationNotifications(context: Context, conversationId: String) {
        if (conversationId.isBlank()) return
        ActiveChatTracker.clearConversationBuffer(context, conversationId)
        val manager = NotificationManagerCompat.from(context)
        manager.cancel("chat_$conversationId".take(64), conversationId.hashCode())
        syncChatGroupSummary(context)
    }

    internal fun syncChatGroupSummary(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return

        val activeChats = ActiveChatTracker.getActiveChatNotifications(context)
        if (activeChats.size < 2) {
            manager.cancel(CHAT_SUMMARY_TAG, CHAT_SUMMARY_ID)
            return
        }

        val totalUnread = activeChats.sumOf { it.unreadCount }
        val inbox = NotificationCompat.InboxStyle()
            .setBigContentTitle("$totalUnread new messages across ${activeChats.size} chats")
        activeChats.takeLast(5).forEach { chat ->
            val latest = chat.lines.lastOrNull()?.body ?: ""
            inbox.addLine("${chat.conversationTitle}: $latest")
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            context,
            CHAT_SUMMARY_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val dismissSummaryIntent = Intent(context, NotificationDismissedReceiver::class.java).apply {
            putExtra(NotificationDismissedReceiver.EXTRA_IS_CHAT_SUMMARY, true)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            CHAT_SUMMARY_ID,
            dismissSummaryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val summary = NotificationCompat.Builder(context, NotificationChannels.MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(BRAND_NAVY)
            .setContentTitle("ConnectPay")
            .setContentText("$totalUnread new messages across ${activeChats.size} chats")
            .setStyle(inbox)
            .setNumber(totalUnread)
            .setGroup(CHAT_GROUP_KEY)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setContentIntent(openAppPending)
            .setDeleteIntent(dismissPending)
            .build()

        runCatching { manager.notify(CHAT_SUMMARY_TAG, CHAT_SUMMARY_ID, summary) }
    }
}
