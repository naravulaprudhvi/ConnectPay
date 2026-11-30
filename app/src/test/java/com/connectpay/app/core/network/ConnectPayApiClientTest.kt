package com.connectpay.app.core.network

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class ConnectPayApiClientTest {

    @Test
    fun `rejects cleartext http URLs in release mode and accepts https`() {
        val releaseHttp = ConnectPayApiClient(
            baseUrl = "http://connectpay.example.com",
            isDebugBuild = false,
        )
        assertFalse(releaseHttp.isConfigured)

        val releaseHttps = ConnectPayApiClient(
            baseUrl = "https://connectpay.example.com",
            isDebugBuild = false,
        )
        assertTrue(releaseHttps.isConfigured)
    }

    @Test
    fun `refreshes Firebase ID token on 401 and throws ConnectPayApiException on failure`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var refreshCalls = 0
        val tokensUsed = mutableListOf<String>()
        var capturedUrl = ""
        val client = ConnectPayApiClient(
            baseUrl = "https://connectpay.example.com/",
            isDebugBuild = false,
            ioDispatcher = dispatcher,
            tokenProvider = { forceRefresh ->
                if (forceRefresh) {
                    refreshCalls += 1
                    "fresh-id-token"
                } else {
                    "stale-id-token"
                }
            },
            transport = { url, token, _ ->
                capturedUrl = url
                tokensUsed += token
                if (token == "stale-id-token") {
                    ApiHttpResponse(401, """{"error":"Expired"}""")
                } else {
                    ApiHttpResponse(200, """{"ok":true,"found":true}""")
                }
            },
        )

        client.postJsonString("/api/users/lookup", """{"query":"alice"}""")
        assertEquals(1, refreshCalls)
        assertEquals("https://connectpay.example.com/api/users/lookup", capturedUrl)
        assertEquals(listOf("stale-id-token", "fresh-id-token"), tokensUsed)

        val rejectingClient = ConnectPayApiClient(
            baseUrl = "https://connectpay.example.com",
            isDebugBuild = false,
            ioDispatcher = dispatcher,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ -> ApiHttpResponse(403, """{"error":"Forbidden"}""") },
        )
        try {
            rejectingClient.postJsonString("/api/collections/contribute", """{"collectionId":"col_123"}""")
            fail("Expected ConnectPayApiException on HTTP 403")
        } catch (ex: ConnectPayApiException) {
            assertEquals(403, ex.statusCode)
        }
    }

    @Test
    fun `retries once on transient 503 or network IOException during Render cold start`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        val coldStartClient = ConnectPayApiClient(
            baseUrl = "https://connectpay.onrender.com",
            isDebugBuild = false,
            ioDispatcher = dispatcher,
            retryDelayMillis = 0L,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                attempts += 1
                if (attempts == 1) {
                    throw IOException("Simulated Render cold start timeout")
                }
                ApiHttpResponse(200, """{"ok":true,"credited":true}""")
            },
        )

        coldStartClient.postJsonString("/api/wallet/ensure", "{}")
        assertEquals(2, attempts)

        var statusAttempts = 0
        val retrying503Client = ConnectPayApiClient(
            baseUrl = "https://connectpay.onrender.com",
            isDebugBuild = false,
            ioDispatcher = dispatcher,
            retryDelayMillis = 0L,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ ->
                statusAttempts += 1
                if (statusAttempts == 1) {
                    ApiHttpResponse(503, """{"error":"Service temporarily unavailable"}""")
                } else {
                    ApiHttpResponse(200, """{"ok":true,"found":false}""")
                }
            },
        )
        retrying503Client.postJsonString("/api/users/lookup", """{"query":"alice"}""")
        assertEquals(2, statusAttempts)

        val failingTimeoutClient = ConnectPayApiClient(
            baseUrl = "https://connectpay.onrender.com",
            isDebugBuild = false,
            ioDispatcher = dispatcher,
            retryDelayMillis = 0L,
            tokenProvider = { "valid-token" },
            transport = { _, _, _ -> throw IOException("Cold start timeout") },
        )
        try {
            failingTimeoutClient.postJsonString("/api/wallet/ensure", "{}")
            fail("Expected ConnectPayApiException after retry exhaustion")
        } catch (ex: ConnectPayApiException) {
            assertEquals(504, ex.statusCode)
        }
    }
}
