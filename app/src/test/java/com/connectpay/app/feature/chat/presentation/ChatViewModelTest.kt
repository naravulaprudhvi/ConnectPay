package com.connectpay.app.feature.chat.presentation

import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatViewModelTest {

    @Test
    fun `filterNonExpired hides expired messages and keeps valid or pending ones`() {
        val now = 1_000_000L
        val messages = listOf(
            Message("1", "a_b", "a", "b", "expired", 100L, expiresAtMillis = now - 1, status = MessageStatus.SENT),
            Message("2", "a_b", "a", "b", "active", 200L, expiresAtMillis = now + 10_000, status = MessageStatus.READ),
            Message("3", "a_b", "a", "b", "pending", null, expiresAtMillis = null, status = MessageStatus.SENT),
        )

        val result = ChatViewModel.filterNonExpired(messages, nowMillis = now)

        assertEquals(listOf("2", "3"), result.map { it.id })
    }

    @Test
    fun `resolveOtherUserId extracts partner for direct chats and returns null for groups`() {
        assertEquals("bob", ChatViewModel.resolveOtherUserId("alice_bob", "alice"))
        assertEquals("alice", ChatViewModel.resolveOtherUserId("alice_bob", "bob"))
        assertNull(ChatViewModel.resolveOtherUserId("grp_12345678", "alice"))
        assertNull(ChatViewModel.resolveOtherUserId("invalid", "alice"))
    }
}
