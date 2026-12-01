package com.connectpay.app.core.network

import com.connectpay.app.BuildConfig
import com.connectpay.app.core.firebase.FirebaseProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class ConnectPayApiException(
    val statusCode: Int,
    override val message: String,
) : Exception(message)

data class ApiHttpResponse(
    val statusCode: Int,
    val body: String,
)

/**
 * Authenticated JSON HTTP client for the ConnectPay Render backend.
 * Allows wallet and Group Collection operations to execute atomically server-side
 * using Firebase Admin SDK even on Firebase Spark plans.
 */
class ConnectPayApiClient(
    private val baseUrl: String = BuildConfig.NOTIFICATION_BACKEND_URL,
    private val isDebugBuild: Boolean = BuildConfig.DEBUG,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val retryDelayMillis: Long = DEFAULT_RETRY_DELAY_MS,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String? = { null },
    private val transport: suspend (url: String, idToken: String, payloadJson: String) -> ApiHttpResponse =
        ::defaultHttpPost,
) {
    constructor(
        firebase: FirebaseProvider,
        baseUrl: String = BuildConfig.NOTIFICATION_BACKEND_URL,
        isDebugBuild: Boolean = BuildConfig.DEBUG,
    ) : this(
        baseUrl = baseUrl,
        isDebugBuild = isDebugBuild,
        retryDelayMillis = DEFAULT_RETRY_DELAY_MS,
        tokenProvider = { forceRefresh ->
            if (!firebase.isConfigured) {
                null
            } else {
                firebase.auth.currentUser?.getIdToken(forceRefresh)?.await()?.token
            }
        },
    )

    val isConfigured: Boolean
        get() = normalizedBaseUrl() != null

    suspend fun postJson(path: String, body: JSONObject): JSONObject =
        postJsonString(path, body.toString())

    suspend fun getJson(path: String): JSONObject =
        requestJson(method = "GET", path = path, payloadJson = null, requireAuth = true)

    suspend fun getPublicJson(path: String): JSONObject =
        requestJson(method = "GET", path = path, payloadJson = null, requireAuth = false)

    internal suspend fun postJsonString(path: String, payloadJson: String): JSONObject =
        requestJson(method = "POST", path = path, payloadJson = payloadJson, requireAuth = true)

    private suspend fun requestJson(
        method: String,
        path: String,
        payloadJson: String?,
        requireAuth: Boolean,
    ): JSONObject = withContext(ioDispatcher) {
        val root = normalizedBaseUrl()
            ?: throw IllegalStateException("Backend server URL is not configured.")
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val endpoint = "$root$normalizedPath"

        var currentToken: String? = if (requireAuth) {
            runCatching { tokenProvider(false) }.getOrNull()
                ?: throw ConnectPayApiException(401, "Sign in to continue.")
        } else {
            null
        }

        var lastResponse: ApiHttpResponse? = null
        var lastNetworkError: IOException? = null

        for (attempt in 1..MAX_ATTEMPTS) {
            lastNetworkError = null
            val attemptResponse = try {
                if (method == "GET") {
                    defaultHttpGet(endpoint, currentToken)
                } else {
                    transport(endpoint, currentToken.orEmpty(), payloadJson ?: "{}")
                }
            } catch (io: IOException) {
                lastNetworkError = io
                null
            }

            if (attemptResponse != null) {
                var effectiveResponse = attemptResponse
                if (requireAuth && effectiveResponse.statusCode == 401) {
                    val refreshed = runCatching { tokenProvider(true) }.getOrNull()
                    if (!refreshed.isNullOrBlank()) {
                        currentToken = refreshed
                        effectiveResponse = try {
                            if (method == "GET") {
                                defaultHttpGet(endpoint, currentToken)
                            } else {
                                transport(endpoint, currentToken, payloadJson ?: "{}")
                            }
                        } catch (io: IOException) {
                            lastNetworkError = io
                            null
                        } ?: continue
                    }
                }

                lastResponse = effectiveResponse
                if (effectiveResponse.statusCode in 200..299) {
                    return@withContext runCatching { JSONObject(effectiveResponse.body) }.getOrNull() ?: JSONObject()
                }
                if (attempt < MAX_ATTEMPTS && isTransientStatusCode(effectiveResponse.statusCode)) {
                    if (retryDelayMillis > 0L) delay(retryDelayMillis)
                    continue
                }
                break
            }

            if (attempt < MAX_ATTEMPTS && retryDelayMillis > 0L) {
                delay(retryDelayMillis)
            }
        }

        lastResponse?.let { response ->
            val json = runCatching { JSONObject(response.body) }.getOrNull()
            val errMsg = json?.optString("error")?.takeIf { it.isNotBlank() }
                ?: "Server returned HTTP ${response.statusCode}."
            throw ConnectPayApiException(response.statusCode, errMsg)
        }

        throw ConnectPayApiException(
            504,
            "Unable to reach ConnectPay backend (server may be waking up). Please retry.",
        ).apply {
            if (lastNetworkError != null) initCause(lastNetworkError)
        }
    }

    private fun isTransientStatusCode(statusCode: Int): Boolean =
        statusCode == 429 || statusCode == 502 || statusCode == 503 || statusCode == 504

    private fun normalizedBaseUrl(): String? {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val isHttps = trimmed.startsWith("https://", ignoreCase = true)
        val isHttp = trimmed.startsWith("http://", ignoreCase = true)
        return if (isHttps || (isDebugBuild && isHttp)) trimmed else null
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 25_000
        private const val READ_TIMEOUT_MS = 45_000
        private const val MAX_ATTEMPTS = 2
        private const val DEFAULT_RETRY_DELAY_MS = 1_500L

        fun defaultHttpPost(endpointUrl: String, idToken: String, payloadJson: String): ApiHttpResponse {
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
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                ApiHttpResponse(code, text)
            } finally {
                connection.disconnect()
            }
        }

        fun defaultHttpGet(endpointUrl: String, idToken: String?): ApiHttpResponse {
            val connection = (URL(endpointUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                if (!idToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $idToken")
                }
            }
            return try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                ApiHttpResponse(code, text)
            } finally {
                connection.disconnect()
            }
        }
    }
}
