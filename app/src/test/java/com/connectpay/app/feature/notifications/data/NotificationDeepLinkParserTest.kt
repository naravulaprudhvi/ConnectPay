package com.connectpay.app.feature.notifications.data

import com.connectpay.app.navigation.NotificationDeepLink
import com.connectpay.app.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NotificationDeepLinkParserTest {

    @Test
    fun `parses chat deep link and resolves chat route`() {
        val deepLink = NotificationDeepLinkParser.fromMap(
            data = mapOf(
                "type" to "NEW_MESSAGE",
                "conversationId" to "alice_bob",
                "relatedUserId" to "alice",
                "deepLink" to "connectpay://chat/alice_bob",
            ),
        )

        assertNotNull(deepLink)
        assertEquals("NEW_MESSAGE", deepLink?.type)
        assertEquals("alice", deepLink?.relatedUserId)
        assertEquals(Routes.chat("alice_bob"), NotificationDeepLinkParser.resolveRoute(deepLink!!))
    }

    @Test
    fun `parses payment and friend request types to expected routes`() {
        val paymentRecv = NotificationDeepLink(type = "MONEY_RECEIVED", transactionId = "tx-1")
        assertEquals(Routes.TRANSACTIONS, NotificationDeepLinkParser.resolveRoute(paymentRecv))

        val paymentSent = NotificationDeepLink(type = "PAYMENT_SENT", transactionId = "tx-2")
        assertEquals(Routes.TRANSACTIONS, NotificationDeepLinkParser.resolveRoute(paymentSent))

        val friendReq = NotificationDeepLink(type = "FRIEND_REQUEST", relatedUserId = "bob")
        assertEquals(Routes.CONTACTS, NotificationDeepLinkParser.resolveRoute(friendReq))

        val friendAcc = NotificationDeepLink(type = "FRIEND_REQUEST_ACCEPTED", relatedUserId = "bob")
        assertEquals(Routes.CONTACTS, NotificationDeepLinkParser.resolveRoute(friendAcc))

        val accountUpdate = NotificationDeepLink(type = "ACCOUNT_ACTIVITY")
        assertEquals(Routes.NOTIFICATIONS, NotificationDeepLinkParser.resolveRoute(accountUpdate))
    }

    @Test
    fun `resolves explicit connectpay deep link URI`() {
        val reqDeepLink = NotificationDeepLinkParser.fromMap(
            data = mapOf("type" to "PAYMENT_REQUEST_CREATED"),
            launchUrl = "connectpay://group-request/req_99",
        )
        val contactsDeepLink = NotificationDeepLinkParser.fromMap(
            data = mapOf("type" to "FRIEND_REQUEST"),
            launchUrl = "connectpay://contacts",
        )
        val txDeepLink = NotificationDeepLinkParser.fromMap(
            data = mapOf("type" to "MONEY_RECEIVED"),
            launchUrl = "connectpay://transactions",
        )

        assertNotNull(reqDeepLink)
        assertEquals(Routes.groupRequestDetail("req_99"), NotificationDeepLinkParser.resolveRoute(reqDeepLink!!))
        assertEquals(Routes.CONTACTS, NotificationDeepLinkParser.resolveRoute(contactsDeepLink!!))
        assertEquals(Routes.TRANSACTIONS, NotificationDeepLinkParser.resolveRoute(txDeepLink!!))
    }

    @Test
    fun `returns null when neither type nor destination is present`() {
        assertNull(NotificationDeepLinkParser.fromMap(emptyMap()))
    }

    @Test
    fun `resolves group collection and transfer deep link URIs`() {
        val collectLink = NotificationDeepLink(
            type = "DEEP_LINK",
            destination = "connectpay://collect?id=col_99887766&t=abc123",
        )
        val transferLink = NotificationDeepLink(
            type = "DEEP_LINK",
            destination = "connectpay://transfer?uid=bob_123",
        )
        assertEquals(
            Routes.contributeCollection("col_99887766", "abc123"),
            NotificationDeepLinkParser.resolveRoute(collectLink),
        )
        assertEquals(
            Routes.sendMoney("bob_123"),
            NotificationDeepLinkParser.resolveRoute(transferLink),
        )
    }
}
