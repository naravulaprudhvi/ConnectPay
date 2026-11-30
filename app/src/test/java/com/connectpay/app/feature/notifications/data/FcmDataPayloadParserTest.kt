package com.connectpay.app.feature.notifications.data

import com.connectpay.app.core.preferences.UserSettings
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FcmDataPayloadParserTest {

    @Test
    fun `parses strict data-only payment payload with custom title and body`() {
        val parsed = FcmDataPayloadParser.parse(
            data = mapOf(
                "type" to "MONEY_RECEIVED",
                "notificationId" to "tx_recv_101",
                "transactionId" to "tx-101",
                "title" to "Money received",
                "body" to "You received ₹500.00 from Alice",
                "channelId" to NotificationChannels.PAYMENTS,
            ),
            settings = UserSettings(paymentNotificationsEnabled = true),
        )

        assertNotNull(parsed)
        assertEquals("tx_recv_101", parsed?.notificationId)
        assertEquals(NotificationType.MONEY_RECEIVED, parsed?.type)
        assertEquals("Money received", parsed?.title)
        assertEquals("You received ₹500.00 from Alice", parsed?.body)
        assertEquals(NotificationChannels.PAYMENTS, parsed?.channelId)
        assertEquals("tx-101", parsed?.transactionId)
    }

    @Test
    fun `masks chat message preview when showMessagePreviewInNotifications is false`() {
        val parsed = FcmDataPayloadParser.parse(
            data = mapOf(
                "type" to "NEW_MESSAGE",
                "notificationId" to "msg_1_bob",
                "conversationId" to "alice_bob",
                "senderName" to "Alice",
                "title" to "Alice",
                "body" to "Secret OTP 4321",
                "channelId" to NotificationChannels.MESSAGES,
            ),
            settings = UserSettings(
                messageNotificationsEnabled = true,
                showMessagePreviewInNotifications = false,
            ),
        )

        assertNotNull(parsed)
        assertEquals("Alice", parsed?.title)
        assertEquals("Alice sent you a new message", parsed?.body)
        assertEquals("alice_bob", parsed?.conversationId)
    }

    @Test
    fun `preserves custom body when showMessagePreviewInNotifications is true`() {
        val parsed = FcmDataPayloadParser.parse(
            data = mapOf(
                "type" to "GROUP_MESSAGE",
                "notificationId" to "msg_2_carol",
                "conversationId" to "grp_1",
                "senderName" to "Alice",
                "groupTitle" to "Roommates",
                "title" to "Alice • Roommates",
                "body" to "Alice: Dinner at 8",
            ),
            settings = UserSettings(
                groupNotificationsEnabled = true,
                showMessagePreviewInNotifications = true,
            ),
        )

        assertNotNull(parsed)
        assertEquals(NotificationType.GROUP_MESSAGE, parsed?.type)
        assertEquals("Alice • Roommates", parsed?.title)
        assertEquals("Alice: Dinner at 8", parsed?.body)
        assertEquals(NotificationChannels.GROUP_MESSAGES, parsed?.channelId)
    }

    @Test
    fun `returns null when notification type is disabled in user settings`() {
        val parsed = FcmDataPayloadParser.parse(
            data = mapOf(
                "type" to "PAYMENT_SENT",
                "notificationId" to "tx_sent_1",
                "title" to "Money sent",
                "body" to "You sent ₹100.00",
            ),
            settings = UserSettings(paymentNotificationsEnabled = false),
        )

        assertNull(parsed)
    }

    @Test
    fun `returns null for completely empty payload`() {
        val parsed = FcmDataPayloadParser.parse(
            data = emptyMap(),
            settings = UserSettings(),
        )

        assertNull(parsed)
    }

    @Test
    fun `falls back to channelFor type when channelId in data is unrecognized`() {
        val parsed = FcmDataPayloadParser.parse(
            data = mapOf(
                "type" to "PAYMENT_REQUEST_CREATED",
                "notificationId" to "req_1",
                "requestId" to "req-abc",
                "title" to "Group payment request",
                "body" to "Split dinner bill",
                "channelId" to "unknown_channel",
            ),
            settings = UserSettings(requestNotificationsEnabled = true),
        )

        assertNotNull(parsed)
        assertEquals(NotificationChannels.PAYMENT_REQUESTS, parsed?.channelId)
        assertEquals("req-abc", parsed?.requestId)
    }

    @Test
    fun `extracts senderId and recipientUid for self and cross-account filtering`() {
        val parsed = FcmDataPayloadParser.parse(
            data = mapOf(
                "type" to "NEW_MESSAGE",
                "notificationId" to "msg_9_bob",
                "conversationId" to "alice_bob",
                "messageId" to "msg_9",
                "senderId" to "alice",
                "recipientUid" to "bob",
                "senderName" to "Alice",
                "title" to "Alice",
                "body" to "Alice: Hi Bob!",
            ),
            settings = UserSettings(
                messageNotificationsEnabled = true,
                showMessagePreviewInNotifications = true,
            ),
        )

        assertNotNull(parsed)
        assertEquals("alice", parsed?.senderId)
        assertEquals("bob", parsed?.recipientUid)
        assertEquals("msg_9", parsed?.messageId)
    }
}
