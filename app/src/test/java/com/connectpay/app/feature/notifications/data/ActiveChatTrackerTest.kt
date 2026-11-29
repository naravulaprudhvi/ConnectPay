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
}
