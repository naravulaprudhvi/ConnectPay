package com.connectpay.app.feature.notifications.data

import java.util.Collections

/**
 * Tracks the currently visible chat conversation and recently displayed notification IDs
 * so duplicate or redundant foreground notifications are suppressed.
 */
object ActiveChatTracker {
    @Volatile
    var activeConversationId: String? = null

    private val shownNotificationIds = Collections.synchronizedSet(LinkedHashSet<String>())

    fun markShownIfNew(notificationId: String): Boolean {
        if (notificationId.isBlank()) return true
        synchronized(shownNotificationIds) {
            if (shownNotificationIds.contains(notificationId)) return false
            if (shownNotificationIds.size > 200) {
                val iterator = shownNotificationIds.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            shownNotificationIds.add(notificationId)
            return true
        }
    }
}
