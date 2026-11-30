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

        ActiveChatTracker.activeConversationId = null
    }
}
