package com.connectpay.app.core.network

import com.connectpay.app.BuildConfig
import com.connectpay.app.core.firebase.FirebaseProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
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

    internal suspend fun postJsonString(path: String, payloadJson: String): JSONObject = withContext(ioDispatcher) {
        val root = normalizedBaseUrl()
            ?: throw IllegalStateException("Backend server URL is not configured.")
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val endpoint = "$root$normalizedPath"

        val initialToken = runCatching { tokenProvider(false) }.getOrNull()
            ?: throw ConnectPayApiException(401, "Sign in to continue.")

        var response = transport(endpoint, initialToken, payloadJson)
        if (response.statusCode == 401) {
            val refreshed = runCatching { tokenProvider(true) }.getOrNull()
            if (!refreshed.isNullOrBlank()) {
                response = transport(endpoint, refreshed, payloadJson)
            }
        }

        val json = runCatching { JSONObject(response.body) }.getOrNull()
        if (response.statusCode !in 200..299) {
            val errMsg = json?.optString("error")?.takeIf { it.isNotBlank() }
                ?: "Server returned HTTP ${response.statusCode}."
            throw ConnectPayApiException(response.statusCode, errMsg)
        }
        json ?: JSONObject()
    }

    private fun normalizedBaseUrl(): String? {
        val trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isBlank()) return null
        val isHttps = trimmed.startsWith("https://", ignoreCase = true)
        val isHttp = trimmed.startsWith("http://", ignoreCase = true)
        return if (isHttps || (isDebugBuild && isHttp)) trimmed else null
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000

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
    }
}
