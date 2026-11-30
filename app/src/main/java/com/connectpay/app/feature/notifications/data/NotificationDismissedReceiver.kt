package com.connectpay.app.feature.notifications.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Clears buffered unread notification preview lines when a user dismisses
 * a conversation notification or the grouped chat summary notification.
 */
class NotificationDismissedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val cid = intent.getStringExtra(EXTRA_CONVERSATION_ID)
        if (!cid.isNullOrBlank()) {
            ActiveChatTracker.clearConversationBuffer(context.applicationContext, cid)
            NotificationHelper.syncChatGroupSummary(context.applicationContext)
        } else if (intent.getBooleanExtra(EXTRA_IS_CHAT_SUMMARY, false)) {
            ActiveChatTracker.clearAllChatBuffers(context.applicationContext)
        }
    }

    companion object {
        const val EXTRA_CONVERSATION_ID = "extra_dismiss_conversation_id"
        const val EXTRA_IS_CHAT_SUMMARY = "extra_dismiss_chat_summary"
    }
}
