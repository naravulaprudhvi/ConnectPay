package com.connectpay.app.feature.notifications.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveChatTrackerTest {

    @Test
    fun `markShownIfNew deduplicates repeated notification ids`() {
        val id = "notif-unique-test-1"
        assertTrue(ActiveChatTracker.markShownIfNew(id))
        assertFalse(ActiveChatTracker.markShownIfNew(id))
    }

    @Test
    fun `isConversationVisible suppresses only when app is foregrounded on that exact conversation`() {
        ActiveChatTracker.activeConversationId = "alice_bob"
        ActiveChatTracker.isAppInForeground = true
        assertTrue(ActiveChatTracker.isConversationVisible("alice_bob"))
        assertFalse(ActiveChatTracker.isConversationVisible("carol_bob"))

        // When app is backgrounded or screen is off, notification must NOT be suppressed.
        ActiveChatTracker.isAppInForeground = false
        assertFalse(ActiveChatTracker.isConversationVisible("alice_bob"))

        // Switching to a different chat must NOT suppress incoming notifications for alice_bob.
        ActiveChatTracker.isAppInForeground = true
        ActiveChatTracker.activeConversationId = "bob_carol"
        assertFalse(ActiveChatTracker.isConversationVisible("alice_bob"))

        ActiveChatTracker.activeConversationId = null
        ActiveChatTracker.isAppInForeground = false
    }

    @Test
    fun `shared notificationId across FCM and OneSignal deduplicates background notifications`() {
        val sharedMsgNotifId = "msg_m_dedup_99_uid_bob"
        // First arrival (e.g., FCM high-priority data payload) posts notification
        assertTrue(ActiveChatTracker.markShownIfNew(sharedMsgNotifId))
        // Second arrival (e.g., OneSignal push for same event) is deduplicated cleanly
        assertFalse(ActiveChatTracker.markShownIfNew(sharedMsgNotifId))
    }
}
