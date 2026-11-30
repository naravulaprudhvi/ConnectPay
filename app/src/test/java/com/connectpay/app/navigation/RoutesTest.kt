package com.connectpay.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutesTest {

    @Test
    fun `conversationIdFor is order independent`() {
        assertEquals("alice_bob", Routes.conversationIdFor("alice", "bob"))
        assertEquals("alice_bob", Routes.conversationIdFor("bob", "alice"))
    }
}
