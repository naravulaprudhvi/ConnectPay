package com.connectpay.app.feature.notifications.data

import android.content.Context
import java.util.Collections

/**
 * Tracks the active chat conversation and persists recently shown notification IDs
 * so duplicate push notifications are suppressed across both live and restarted processes.
 */
object ActiveChatTracker {
    private const val PREFS_NAME = "connectpay_notif_dedup"
    private const val KEY_IDS = "recent_ids"
    private const val MAX_IDS = 120

    @Volatile
    var activeConversationId: String? = null

    private val shownNotificationIds = Collections.synchronizedSet(LinkedHashSet<String>())

    fun markShownIfNew(notificationId: String, context: Context? = null): Boolean {
        if (notificationId.isBlank()) return true
        synchronized(shownNotificationIds) {
            if (context != null && shownNotificationIds.isEmpty()) {
                val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_IDS, null)
                if (!stored.isNullOrBlank()) {
                    stored.split("|").filter { it.isNotBlank() }.forEach { shownNotificationIds.add(it) }
                }
            }
            if (shownNotificationIds.contains(notificationId)) return false
            while (shownNotificationIds.size >= MAX_IDS) {
                val iterator = shownNotificationIds.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            shownNotificationIds.add(notificationId)
            if (context != null) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_IDS, shownNotificationIds.joinToString("|"))
                    .apply()
            }
            return true
        }
    }
}
