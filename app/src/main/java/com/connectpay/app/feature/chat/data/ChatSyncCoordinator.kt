package com.connectpay.app.feature.chat.data

import android.util.Log
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.notifications.data.ActiveChatTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates a single session-level Firestore conversation observer to:
 * 1. Compute the live overall unread message badge count across all conversations, and
 * 2. Acknowledge `DELIVERED` receipts when the user's device is online or reconnects
 *    while outside the specific chat screen.
 */
class ChatSyncCoordinator(
    private val chatRepository: ChatRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private var boundUid: String? = null

    private val lastAckTimestampByConversation = ConcurrentHashMap<String, Long>()

    private val _totalUnreadMessages = MutableStateFlow(0)
    val totalUnreadMessages: StateFlow<Int> = _totalUnreadMessages.asStateFlow()

    fun startForUser(uid: String) {
        if (uid.isBlank()) return
        if (boundUid == uid && activeJob?.isActive == true) return
        stop()
        boundUid = uid
        activeJob = scope.launch {
            chatRepository.observeConversations(uid)
                .catch { err ->
                    Log.w(TAG, "Conversation sync stream error: ${err.message}")
                }
                .collect { conversations ->
                    _totalUnreadMessages.value = computeTotalUnread(conversations, uid)
                    acknowledgeIncomingDeliveries(conversations, uid)
                }
        }
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
        boundUid = null
        lastAckTimestampByConversation.clear()
        _totalUnreadMessages.value = 0
    }

    private suspend fun acknowledgeIncomingDeliveries(
        conversations: List<Conversation>,
        uid: String,
    ) {
        for (conv in conversations) {
            if (ActiveChatTracker.isConversationVisible(conv.id)) continue
            val hasUnread = conv.unreadCountFor(uid) > 0
            val lastSenderIsOther = !conv.lastMessageSenderId.isNullOrBlank() &&
                conv.lastMessageSenderId != uid
            if (!hasUnread && !lastSenderIsOther) continue

            val marker = conv.updatedAtMillis ?: continue
            val prevMarker = lastAckTimestampByConversation[conv.id]
            if (prevMarker != null && marker <= prevMarker) continue

            lastAckTimestampByConversation[conv.id] = marker
            chatRepository.acknowledgePendingDeliveriesForConversation(conv, uid)
                .onFailure {
                    // Clear marker so transient offline/reconnect failures retry on next emission.
                    lastAckTimestampByConversation.remove(conv.id, marker)
                }
        }
    }

    companion object {
        private const val TAG = "ConnectPayChatSync"

        internal fun computeTotalUnread(
            conversations: List<Conversation>,
            currentUid: String,
            visibleConversationId: String? = null,
        ): Int = conversations.sumOf { conv ->
            if (!visibleConversationId.isNullOrBlank() && conv.id == visibleConversationId) {
                0
            } else {
                conv.unreadCountFor(currentUid)
            }
        }
    }
}
