package com.connectpay.app.feature.notifications.data

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections

data class ChatNotificationLine(
    val senderName: String,
    val body: String,
    val timestampMillis: Long,
)

data class ConversationNotificationSnapshot(
    val conversationId: String,
    val conversationTitle: String,
    val isGroup: Boolean,
    val unreadCount: Int,
    val lines: List<ChatNotificationLine>,
)

/**
 * Tracks foreground/background state, the currently open chat screen, persistent duplicate
 * notification suppression, and per-conversation unread notification lines for WhatsApp-style grouping.
 */
object ActiveChatTracker {
    private const val PREFS_NAME = "connectpay_notif_dedup"
    private const val KEY_IDS = "recent_ids"
    private const val KEY_CHAT_BUFFERS = "chat_buffers_v1"
    private const val MAX_IDS = 120
    private const val MAX_LINES_PER_CHAT = 6

    @Volatile
    var isAppInForeground: Boolean = false

    @Volatile
    var activeConversationId: String? = null

    private val shownNotificationIds = Collections.synchronizedSet(LinkedHashSet<String>())
    private val bufferLock = Any()

    fun isConversationVisible(conversationId: String?, context: Context? = null): Boolean {
        if (conversationId.isNullOrBlank() || !isAppInForeground || activeConversationId != conversationId) {
            return false
        }
        if (context != null) {
            val pm = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull()
            if (pm != null && !pm.isInteractive) return false
            val km = runCatching { context.getSystemService(KeyguardManager::class.java) }.getOrNull()
            if (km != null && km.isKeyguardLocked) return false
        }
        return true
    }

    fun markShownIfNew(notificationId: String, context: Context? = null): Boolean {
        if (notificationId.isBlank()) return true
        synchronized(shownNotificationIds) {
            if (context != null && shownNotificationIds.isEmpty()) {
                val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_IDS, null)
                if (!stored.isNullOrBlank()) {
                    stored.split("|").filter { it.isNotBlank() }.forEach { shownNotificationIds.add(it) }
                }
            }
            if (shownNotificationIds.contains(notificationId)) return false
            while (shownNotificationIds.size >= MAX_IDS) {
                val iterator = shownNotificationIds.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
            shownNotificationIds.add(notificationId)
            if (context != null) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_IDS, shownNotificationIds.joinToString("|"))
                    .apply()
            }
            return true
        }
    }

    fun recordChatNotificationLine(
        context: Context,
        conversationId: String,
        conversationTitle: String,
        isGroup: Boolean,
        senderName: String,
        body: String,
        timestampMillis: Long = System.currentTimeMillis(),
        reportedUnreadCount: Int? = null,
    ): ConversationNotificationSnapshot {
        synchronized(bufferLock) {
            val all = readBuffersLocked(context).toMutableMap()
            val existing = all[conversationId]
            val updatedLines = (existing?.lines.orEmpty() + ChatNotificationLine(senderName, body, timestampMillis))
                .takeLast(MAX_LINES_PER_CHAT)
            val nextCount = maxOf(
                (existing?.unreadCount ?: 0) + 1,
                reportedUnreadCount ?: 0,
            )
            val snapshot = ConversationNotificationSnapshot(
                conversationId = conversationId,
                conversationTitle = conversationTitle.ifBlank { existing?.conversationTitle ?: senderName },
                isGroup = isGroup || (existing?.isGroup == true),
                unreadCount = nextCount,
                lines = updatedLines,
            )
            all[conversationId] = snapshot
            writeBuffersLocked(context, all)
            return snapshot
        }
    }

    fun getActiveChatNotifications(context: Context): List<ConversationNotificationSnapshot> {
        synchronized(bufferLock) {
            return readBuffersLocked(context).values.toList()
        }
    }

    fun clearConversationBuffer(context: Context, conversationId: String) {
        synchronized(bufferLock) {
            val all = readBuffersLocked(context).toMutableMap()
            if (all.remove(conversationId) != null) {
                writeBuffersLocked(context, all)
            }
        }
    }

    fun clearAllChatBuffers(context: Context) {
        synchronized(bufferLock) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_CHAT_BUFFERS)
                .apply()
        }
    }

    private fun readBuffersLocked(context: Context): Map<String, ConversationNotificationSnapshot> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CHAT_BUFFERS, null)
            ?.takeIf { it.isNotBlank() }
            ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            val result = LinkedHashMap<String, ConversationNotificationSnapshot>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val cid = keys.next()
                val obj = root.optJSONObject(cid) ?: continue
                val linesArr = obj.optJSONArray("lines") ?: JSONArray()
                val lines = buildList {
                    for (i in 0 until linesArr.length()) {
                        val item = linesArr.optJSONObject(i) ?: continue
                        add(
                            ChatNotificationLine(
                                senderName = item.optString("sender", "ConnectPay"),
                                body = item.optString("body", ""),
                                timestampMillis = item.optLong("ts", System.currentTimeMillis()),
                            ),
                        )
                    }
                }
                result[cid] = ConversationNotificationSnapshot(
                    conversationId = cid,
                    conversationTitle = obj.optString("title", "Chat"),
                    isGroup = obj.optBoolean("isGroup", false),
                    unreadCount = obj.optInt("unreadCount", lines.size).coerceAtLeast(1),
                    lines = lines,
                )
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun writeBuffersLocked(
        context: Context,
        buffers: Map<String, ConversationNotificationSnapshot>,
    ) {
        val root = JSONObject()
        for ((cid, snap) in buffers) {
            val linesArr = JSONArray()
            for (line in snap.lines) {
                linesArr.put(
                    JSONObject()
                        .put("sender", line.senderName)
                        .put("body", line.body)
                        .put("ts", line.timestampMillis),
                )
            }
            root.put(
                cid,
                JSONObject()
                    .put("title", snap.conversationTitle)
                    .put("isGroup", snap.isGroup)
                    .put("unreadCount", snap.unreadCount)
                    .put("lines", linesArr),
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHAT_BUFFERS, root.toString())
            .apply()
    }
}
