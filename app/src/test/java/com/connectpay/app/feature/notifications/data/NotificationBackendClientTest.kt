package com.connectpay.app.feature.notifications.data

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class NotificationBackendClientTest {

    @Test
    fun `blank backend url is a safe no-op`() = runTest {
        var called = false
        val client = NotificationBackendClient(
            baseUrl = "",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            tokenProvider = { "token-123" },
            transport = { _, _, _ ->
                called = true
                200
            },
            retryDelayMillis = 0L,
        )

        val result = client.dispatchChatMessageNotification("conv_1", "msg_1")
        assertFalse(result)
        assertFalse(called)
    }

    @Test
    fun `sends bearer token and only conversationId and messageId`() = runTest {
        var capturedUrl = ""
        var capturedToken = ""
        var capturedBody = ""
        val client = NotificationBackendClient(
            baseUrl = "https://connectpay-notify.onrender.com/",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            tokenProvider = { "firebase-jwt-abc" },
            transport = { url, token, body ->
                capturedUrl = url
                capturedToken = token
                capturedBody = body
                200
            },
            retryDelayMillis = 0L,
        )

        val ok = client.dispatchChatMessageNotification("u1_u2", "m99")
        assertTrue(ok)
        assertEquals("https://connectpay-notify.onrender.com/api/notifications/chat-message", capturedUrl)
        assertEquals("firebase-jwt-abc", capturedToken)
        assertEquals("""{"conversationId":"u1_u2","messageId":"m99"}""", capturedBody)
    }

    @Test
    fun `refreshes token once on 401 and succeeds`() = runTest {
        val tokens = mutableListOf<String>()
        val client = NotificationBackendClient(
            baseUrl = "https://connectpay-notify.onrender.com",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            tokenProvider = { forceRefresh -> if (forceRefresh) "fresh-token" else "stale-token" },
            transport = { _, token, _ ->
                tokens += token
                if (token == "stale-token") 401 else 200
            },
            retryDelayMillis = 0L,
        )

        assertTrue(client.dispatchChatMessageNotification("c1", "m1"))
        assertEquals(listOf("stale-token", "fresh-token"), tokens)
    }

    @Test
    fun `network timeout retries once and returns false without throwing`() = runTest {
        var attempts = 0
        val client = NotificationBackendClient(
            baseUrl = "https://connectpay-notify.onrender.com",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                attempts++
                throw IOException("Render server sleeping")
            },
            retryDelayMillis = 0L,
        )

        val result = client.dispatchChatMessageNotification("c1", "m2")
        assertFalse(result)
        assertEquals(2, attempts)
    }

    @Test
    fun `notifyChatMessageAsync never throws when offline and deduplicates concurrent messageId`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var calls = 0
        val client = NotificationBackendClient(
            baseUrl = "https://connectpay-notify.onrender.com",
            ioDispatcher = dispatcher,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                calls++
                throw IOException("Connection refused")
            },
            retryDelayMillis = 0L,
        )

        client.notifyChatMessageAsync("c1", "msg-dup-1")
        client.notifyChatMessageAsync("c1", "msg-dup-1")
        testScheduler.advanceUntilIdle()

        // First launch claims msg-dup-1 (1 attempt + 1 bounded retry = 2); duplicate concurrent call skipped.
        assertEquals(2, calls)
    }

    @Test
    fun `http urls are rejected in release builds and allowed in debug builds`() = runTest {
        var releaseCalls = 0
        val releaseClient = NotificationBackendClient(
            baseUrl = "http://connectpay-notify.onrender.com",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            isDebugBuild = false,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                releaseCalls++
                200
            },
            retryDelayMillis = 0L,
        )

        assertFalse(releaseClient.dispatchChatMessageNotification("c1", "m1"))
        assertEquals(0, releaseCalls)

        var debugCalls = 0
        val debugClient = NotificationBackendClient(
            baseUrl = "http://10.0.2.2:3000",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            isDebugBuild = true,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                debugCalls++
                200
            },
            retryDelayMillis = 0L,
        )

        assertTrue(debugClient.dispatchChatMessageNotification("c1", "m2"))
        assertEquals(1, debugCalls)
    }

    @Test
    fun `http 503 triggers bounded retry and recovers when backend succeeds`() = runTest {
        var attempts = 0
        val client = NotificationBackendClient(
            baseUrl = "https://connectpay-notify.onrender.com",
            ioDispatcher = StandardTestDispatcher(testScheduler),
            isDebugBuild = false,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                attempts++
                if (attempts == 1) 503 else 200
            },
            retryDelayMillis = 0L,
        )

        assertTrue(client.dispatchChatMessageNotification("c1", "m-503"))
        assertEquals(2, attempts)
    }

    @Test
    fun `buildChatMessageJson escapes all JSON control characters below U+0020`() {
        val raw = "id_\u0000_\u0007_\b_\u000C_\n_\r_\t_\u001F_\"_\\"
        val json = NotificationBackendClient.buildChatMessageJson(raw, "m1")
        assertEquals(
            """{"conversationId":"id_\u0000_\u0007_\b_\f_\n_\r_\t_\u001f_\"_\\","messageId":"m1"}""",
            json,
        )
    }
}
