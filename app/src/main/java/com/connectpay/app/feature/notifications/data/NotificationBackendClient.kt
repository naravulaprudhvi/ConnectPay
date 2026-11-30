package com.connectpay.app.feature.notifications.data

import android.util.Log
import com.connectpay.app.BuildConfig
import com.connectpay.app.core.firebase.FirebaseProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/**
 * Lightweight, non-failing client that notifies the external Render Express backend
 * after a chat message is committed to Firestore.
 *
 * Failures are isolated and logged safely (never logging Firebase ID tokens) so
 * sending a chat message never fails even if the backend is offline or unconfigured.
 */
class NotificationBackendClient(
    private val baseUrl: String = BuildConfig.NOTIFICATION_BACKEND_URL,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isDebugBuild: Boolean = BuildConfig.DEBUG,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String? = { null },
    private val transport: suspend (endpointUrl: String, idToken: String, payloadJson: String) -> Int =
        ::defaultHttpPost,
    private val retryDelayMillis: Long = RETRY_DELAY_MILLIS,
) {
    constructor(
        firebase: FirebaseProvider,
        baseUrl: String = BuildConfig.NOTIFICATION_BACKEND_URL,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        isDebugBuild: Boolean = BuildConfig.DEBUG,
    ) : this(
        baseUrl = baseUrl,
        ioDispatcher = ioDispatcher,
        isDebugBuild = isDebugBuild,
        tokenProvider = { forceRefresh ->
            if (!firebase.isConfigured) {
                null
            } else {
                firebase.auth.currentUser?.getIdToken(forceRefresh)?.await()?.token
            }
        },
    )

    private val backgroundScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val inFlightMessageIds = Collections.synchronizedSet(HashSet<String>())
    @Volatile
    private var warmUpAttempted = false

    /**
     * Fires a best-effort non-blocking `/health` ping so Render Free Tier wakes up
     * early when a signed-in session opens, reducing cold-start latency for chats & transfers.
     */
    fun warmUpBackendAsync() {
        val healthUrl = normalizedHealthUrl() ?: return
        if (warmUpAttempted) return
        warmUpAttempted = true
        backgroundScope.launch {
            runCatching {
                val connection = (URL(healthUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                }
                try {
                    connection.responseCode
                } finally {
                    connection.disconnect()
                }
            }.onFailure { err ->
                warmUpAttempted = false
                Log.d(TAG, "Backend warm-up ping deferred: ${err.javaClass.simpleName}")
            }
        }
    }

    /**
     * Triggers chat push delivery asynchronously after Firestore write succeeds.
     * Prevents duplicate concurrent dispatches for the same [messageId] and never throws.
     */
    fun notifyChatMessageAsync(conversationId: String, messageId: String) {
        val endpoint = normalizedEndpointUrl()
        if (endpoint == null) {
            Log.w(TAG, "Chat push skipped: NOTIFICATION_BACKEND_URL is not configured or invalid")
            return
        }
        if (conversationId.isBlank() || messageId.isBlank()) return
        if (!inFlightMessageIds.add(messageId)) return

        backgroundScope.launch {
            try {
                dispatchWithSafeRetry(endpoint, conversationId, messageId)
            } catch (t: Throwable) {
                Log.w(TAG, "Chat notification trigger failed safely: ${t.javaClass.simpleName}")
            } finally {
                inFlightMessageIds.remove(messageId)
            }
        }
    }

    internal suspend fun dispatchChatMessageNotification(
        conversationId: String,
        messageId: String,
    ): Boolean {
        val endpoint = normalizedEndpointUrl() ?: return false
        if (conversationId.isBlank() || messageId.isBlank()) return false
        return dispatchWithSafeRetry(endpoint, conversationId, messageId)
    }

    private suspend fun dispatchWithSafeRetry(
        endpoint: String,
        conversationId: String,
        messageId: String,
    ): Boolean = withContext(ioDispatcher) {
        val payloadJson = buildChatMessageJson(conversationId, messageId)

        val token = runCatching { tokenProvider(false) }.getOrNull()
        if (token.isNullOrBlank()) {
            Log.w(TAG, "Skipped chat notification API call: no Firebase ID token available")
            return@withContext false
        }

        val firstAttempt = runCatching { transport(endpoint, token, payloadJson) }
        val statusCode = firstAttempt.getOrNull()

        if (statusCode != null && statusCode in 200..299) {
            return@withContext true
        }

        // Refresh ID token once on 401; otherwise perform at most one bounded retry on transient failures.
        if (statusCode == 401) {
            val refreshed = runCatching { tokenProvider(true) }.getOrNull()
            if (!refreshed.isNullOrBlank()) {
                val retryCode = runCatching { transport(endpoint, refreshed, payloadJson) }.getOrNull()
                if (retryCode != null && retryCode in 200..299) {
                    return@withContext true
                }
                Log.w(TAG, "Notification backend returned HTTP ${retryCode ?: "error"} after token refresh")
                return@withContext false
            }
        } else if (statusCode == null || statusCode >= 500 || statusCode == 429) {
            if (retryDelayMillis > 0L) {
                delay(retryDelayMillis)
            }
            val retryResult = runCatching { transport(endpoint, token, payloadJson) }
            val retryCode = retryResult.getOrNull()
            if (retryCode != null && retryCode in 200..299) {
                return@withContext true
            }
            Log.w(
                TAG,
                "Notification backend retry failed safely (status=${retryCode ?: retryResult.exceptionOrNull()?.javaClass?.simpleName})",
            )
            return@withContext false
        }

        Log.w(TAG, "Notification backend returned HTTP ${statusCode ?: "error"}")
        false
    }

    private fun normalizedBaseUrl(): String? {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val isHttps = trimmed.startsWith("https://", ignoreCase = true)
        val isHttp = trimmed.startsWith("http://", ignoreCase = true)
        if (!isHttps && !(isDebugBuild && isHttp)) {
            if (isHttp) {
                Log.w(TAG, "Rejected cleartext HTTP notification backend URL in release build")
            }
            return null
        }
        return trimmed
    }

    private fun normalizedEndpointUrl(): String? =
        normalizedBaseUrl()?.let { "$it$CHAT_MESSAGE_PATH" }

    private fun normalizedHealthUrl(): String? =
        normalizedBaseUrl()?.let { "$it$HEALTH_PATH" }

    internal companion object {
        const val TAG = "ConnectPayNotifApi"
        const val CHAT_MESSAGE_PATH = "/api/notifications/chat-message"
        const val HEALTH_PATH = "/health"
        const val CONNECT_TIMEOUT_MS = 25_000
        const val READ_TIMEOUT_MS = 45_000
        const val RETRY_DELAY_MILLIS = 1_500L

        internal fun buildChatMessageJson(conversationId: String, messageId: String): String =
            """{"conversationId":"${escapeJson(conversationId)}","messageId":"${escapeJson(messageId)}"}"""

        private fun escapeJson(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }

        fun defaultHttpPost(endpointUrl: String, idToken: String, payloadJson: String): Int {
            val connection = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $idToken")
            }
            return try {
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payloadJson)
                    writer.flush()
                }
                connection.responseCode
            } finally {
                connection.disconnect()
            }
        }
    }
}
