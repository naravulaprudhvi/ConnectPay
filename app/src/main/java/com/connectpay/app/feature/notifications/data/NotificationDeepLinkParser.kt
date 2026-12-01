package com.connectpay.app.feature.notifications.data

import android.content.Intent
import com.connectpay.app.navigation.NotificationDeepLink
import com.connectpay.app.navigation.Routes
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * Parses notification click payloads from Android [Intent] extras or OneSignal
 * `additionalData` / `launchURL` into [NotificationDeepLink] destinations.
 */
object NotificationDeepLinkParser {

    fun fromIntent(intent: Intent?): NotificationDeepLink? {
        val extras = intent?.extras
        val type = extras?.getString(ConnectPayMessagingService.EXTRA_NOTIFICATION_TYPE)
            ?: extras?.getString("type")
        if (type != null) {
            return NotificationDeepLink(
                type = type.uppercase(Locale.US),
                conversationId = extras?.getString(ConnectPayMessagingService.EXTRA_CONVERSATION_ID)
                    ?: extras?.getString("conversationId"),
                requestId = extras?.getString(ConnectPayMessagingService.EXTRA_REQUEST_ID)
                    ?: extras?.getString("requestId"),
                transactionId = extras?.getString(ConnectPayMessagingService.EXTRA_TRANSACTION_ID)
                    ?: extras?.getString("transactionId"),
                relatedUserId = extras?.getString("relatedUserId"),
                relatedId = extras?.getString("relatedId"),
                destination = extras?.getString("deepLink") ?: extras?.getString("destination"),
            )
        }
        val viewUri = intent?.dataString?.trim()?.takeIf { it.startsWith("connectpay://", ignoreCase = true) }
        return if (viewUri != null) {
            NotificationDeepLink(type = "DEEP_LINK", destination = viewUri)
        } else {
            null
        }
    }

    fun fromOneSignalPayload(additionalData: JSONObject?, launchUrl: String? = null): NotificationDeepLink? {
        val map = mutableMapOf<String, String>()
        if (additionalData != null) {
            val keys = additionalData.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = additionalData.optString(key, "").trim()
                if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                    map[key] = value
                }
            }
        }
        return fromMap(map, launchUrl)
    }

    fun fromMap(data: Map<String, String>, launchUrl: String? = null): NotificationDeepLink? {
        val rawType = data["type"]?.trim()?.takeIf { it.isNotEmpty() }
        val destination = data["deepLink"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: data["destination"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: launchUrl?.trim()?.takeIf { it.isNotEmpty() }

        if (rawType == null && destination == null) return null

        return NotificationDeepLink(
            type = (rawType ?: "ACCOUNT_ACTIVITY").uppercase(Locale.US),
            conversationId = data["conversationId"]?.takeIf { it.isNotBlank() },
            requestId = data["requestId"]?.takeIf { it.isNotBlank() },
            transactionId = data["transactionId"]?.takeIf { it.isNotBlank() },
            relatedUserId = data["relatedUserId"]?.takeIf { it.isNotBlank() },
            relatedId = data["relatedId"]?.takeIf { it.isNotBlank() },
            destination = destination,
        )
    }

    fun resolveRoute(deepLink: NotificationDeepLink): String {
        resolveDestinationUri(deepLink.destination)?.let { return it }

        return when (deepLink.type.uppercase(Locale.US)) {
            "NEW_MESSAGE", "GROUP_MESSAGE" -> {
                val cid = deepLink.conversationId ?: deepLink.relatedId
                if (!cid.isNullOrBlank()) Routes.chat(cid) else Routes.NOTIFICATIONS
            }
            "PAYMENT_REQUEST_CREATED", "PAYMENT_REQUEST_PAID", "PAYMENT_REQUEST_EXPIRED" -> {
                val reqId = deepLink.requestId ?: deepLink.relatedId
                val cid = deepLink.conversationId
                when {
                    !reqId.isNullOrBlank() -> Routes.groupRequestDetail(reqId)
                    !cid.isNullOrBlank() -> Routes.chat(cid)
                    else -> Routes.NOTIFICATIONS
                }
            }
            "MONEY_RECEIVED", "PAYMENT_SENT", "PAYMENT_FAILED" -> Routes.TRANSACTIONS
            "FRIEND_REQUEST", "FRIEND_REQUEST_ACCEPTED" -> Routes.CONTACTS
            else -> Routes.NOTIFICATIONS
        }
    }

    private fun resolveDestinationUri(rawDestination: String?): String? {
        val dest = rawDestination?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!dest.startsWith("connectpay://", ignoreCase = true)) {
            return null
        }
        val uri = runCatching { URI.create(dest) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val firstSegment = uri.path
            ?.trim('/')
            ?.split('/')
            ?.firstOrNull { it.isNotBlank() }
        val queryParams = parseQueryParams(uri.rawQuery)
        return when (host) {
            "chat" -> (firstSegment ?: queryParams["conversationId"])
                ?.takeIf { it.isNotBlank() }
                ?.let(Routes::chat)
                ?: Routes.NOTIFICATIONS
            "group-request", "request" -> (firstSegment ?: queryParams["requestId"])
                ?.takeIf { it.isNotBlank() }
                ?.let(Routes::groupRequestDetail)
                ?: Routes.NOTIFICATIONS
            "collect" -> {
                val id = (firstSegment ?: queryParams["id"])?.takeIf { it.isNotBlank() }
                if (id != null) Routes.contributeCollection(id, queryParams["t"]) else Routes.COLLECTIONS_HUB
            }
            "transfer" -> {
                val uid = (firstSegment ?: queryParams["uid"])?.takeIf { it.isNotBlank() }
                Routes.sendMoney(uid)
            }
            "wallet" -> Routes.WALLET
            "pro" -> Routes.PRO
            "transactions" -> Routes.TRANSACTIONS
            "contacts" -> Routes.CONTACTS
            "notifications" -> Routes.NOTIFICATIONS
            "settings" -> Routes.SETTINGS
            "home" -> Routes.HOME
            else -> null
        }
    }

    private fun parseQueryParams(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val key = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull()
                ?: return@mapNotNull null
            val value = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
                ?: return@mapNotNull null
            key to value
        }.toMap()
    }
}
