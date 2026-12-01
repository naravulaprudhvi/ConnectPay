package com.connectpay.app.feature.chat.presentation

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.ConversationType
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.requests.domain.model.GroupPaymentRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ChatUiData(
    val conversationId: String,
    val conversation: Conversation? = null,
    val currentUserId: String,
    val isCurrentUserProActive: Boolean = false,
    val otherUser: UserProfile? = null,
    val otherUserId: String? = null,
    val memberDirectory: Map<String, UserProfile> = emptyMap(),
    val messages: List<Message> = emptyList(),
    val groupRequests: List<GroupPaymentRequest> = emptyList(),
    val isSending: Boolean = false,
    val sendError: String? = null,
) {
    val isGroup: Boolean get() = conversation?.type == ConversationType.GROUP
}

class ChatViewModel(
    private val conversationId: String,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val chatRepository: ChatRepository,
    private val paymentRequestRepository: PaymentRequestRepository,
) : ViewModel() {

    private val isSending = MutableStateFlow(false)
    private val sendError = MutableStateFlow<String?>(null)
    private val isConversationVisible = MutableStateFlow(true)
    private val markedDeliveredMessageIds = mutableSetOf<String>()
    private val markedReadMessageIds = mutableSetOf<String>()
    private var clearedStaleUnread = false

    private val _uiState = MutableStateFlow<UiState<ChatUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<ChatUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadChat()
    }

    fun retry() = loadChat()

    fun clearSendError() {
        sendError.value = null
    }

    fun setConversationVisible(visible: Boolean) {
        isConversationVisible.value = visible
    }

    fun sendMessage(
        content: String,
        imageUri: Uri? = null,
        onSent: () -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        val currentState = (_uiState.value as? UiState.Success)?.data ?: return
        val isGroup = currentState.isGroup
        val receiverId = if (isGroup) "" else currentState.otherUserId.orEmpty()
        if (!isGroup && receiverId.isBlank()) {
            sendError.value = "Recipient could not be resolved."
            return
        }
        val clean = content.trim()
        if (clean.isEmpty() && imageUri == null) return

        viewModelScope.launch {
            isSending.value = true
            sendError.value = null
            chatRepository.sendMessage(
                conversationId = conversationId,
                receiverId = receiverId,
                content = clean,
                imageUri = imageUri,
                isGroup = isGroup,
            ).fold(
                onSuccess = {
                    isSending.value = false
                    onSent()
                },
                onFailure = { e ->
                    isSending.value = false
                    val errMsg = e.localizedMessage ?: "Failed to send message."
                    sendError.value = errMsg
                    onFailure(errMsg)
                },
            )
        }
    }

    fun deleteForMe(messageId: String) {
        val currentUid = authRepository.currentUserId ?: return
        viewModelScope.launch {
            sendError.value = null
            chatRepository.deleteMessageForMe(
                conversationId = conversationId,
                messageId = messageId,
                currentUserId = currentUid,
            ).onFailure { e ->
                sendError.value = e.localizedMessage ?: "Could not delete message."
            }
        }
    }

    fun deleteForEveryone(messageId: String) {
        val currentState = (_uiState.value as? UiState.Success)?.data ?: return
        val currentUid = authRepository.currentUserId ?: return
        if (!currentState.isCurrentUserProActive) {
            sendError.value = "Delete for everyone requires ConnectPay Pro."
            return
        }
        val target = currentState.messages.firstOrNull { it.id == messageId } ?: return
        if (target.senderId != currentUid || target.deletedForEveryone) return

        viewModelScope.launch {
            sendError.value = null
            chatRepository.deleteMessageForEveryone(
                conversationId = conversationId,
                messageId = messageId,
                currentUserId = currentUid,
                isGroup = currentState.isGroup,
            ).onFailure { e ->
                sendError.value = e.localizedMessage ?: "Could not delete message for everyone."
            }
        }
    }

    fun clearChatHistory(onSuccess: (Int) -> Unit = {}) {
        val currentState = (_uiState.value as? UiState.Success)?.data ?: return
        val currentUid = authRepository.currentUserId ?: return
        if (!currentState.isCurrentUserProActive) {
            sendError.value = "Clearing complete chat history requires ConnectPay Pro."
            return
        }
        viewModelScope.launch {
            sendError.value = null
            chatRepository.clearChatHistoryForMe(
                conversationId = conversationId,
                currentUserId = currentUid,
            ).fold(
                onSuccess = { clearedCount -> onSuccess(clearedCount) },
                onFailure = { e ->
                    sendError.value = e.localizedMessage ?: "Could not clear chat history."
                },
            )
        }
    }

    private fun loadChat() {
        observeJob?.cancel()
        val currentUid = authRepository.currentUserId
        if (!authRepository.isFirebaseConfigured || currentUid == null) {
            _uiState.value = UiState.Success(
                ChatUiData(
                    conversationId = conversationId,
                    currentUserId = "preview",
                    otherUser = UserProfile(uid = "demo", username = "Demo Contact", email = "demo@connectpay.app"),
                    otherUserId = "demo",
                    messages = emptyList(),
                ),
            )
            return
        }

        val fallbackOtherUid = resolveOtherUserId(conversationId, currentUid)
        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            combine(
                combine(
                    chatRepository.observeConversation(conversationId),
                    chatRepository.observeMessages(conversationId),
                    paymentRequestRepository.observeRequestsForConversation(conversationId),
                    authRepository.observeCurrentUserProfile(),
                ) { conv, messages, requests, selfProfile ->
                    ChatStreams(conv, messages, requests, selfProfile)
                },
                isSending,
                sendError,
                isConversationVisible,
            ) { (conv, messages, requests, selfProfile), sending, error, visible ->
                val isGroup = conv?.type == ConversationType.GROUP
                val resolvedOtherId = if (isGroup) {
                    null
                } else {
                    conv?.participantIds?.firstOrNull { it != currentUid }
                        ?: fallbackOtherUid
                        ?: messages.firstOrNull { it.senderId != currentUid }?.senderId
                        ?: messages.firstOrNull { it.receiverId != currentUid }?.receiverId
                }

                val memberIds = buildSet {
                    conv?.participantIds?.forEach(::add)
                    resolvedOtherId?.let(::add)
                    messages.forEach { add(it.senderId) }
                }
                val users = userRepository.getUsersByIds(memberIds)

                if (visible) {
                    // Case A: Chat is actively visible in foreground -> mark incoming messages READ.
                    val toMarkRead = messages
                        .filter { msg ->
                            if (msg.isDeletedFor(currentUid)) return@filter false
                            if (msg.senderId == currentUid) return@filter false
                            if (msg.id in markedReadMessageIds) return@filter false
                            if (isGroup) currentUid !in msg.readBy else msg.status != MessageStatus.READ
                        }
                        .map { it.id }

                    if (toMarkRead.isNotEmpty()) {
                        markedReadMessageIds.addAll(toMarkRead)
                        markedDeliveredMessageIds.addAll(toMarkRead)
                        clearedStaleUnread = true
                        launch {
                            chatRepository.markMessagesAsRead(
                                conversationId = conversationId,
                                messageIds = toMarkRead,
                                currentUserId = currentUid,
                                isGroup = isGroup,
                            ).onFailure {
                                markedReadMessageIds.removeAll(toMarkRead.toSet())
                                clearedStaleUnread = false
                            }
                        }
                    } else if (!clearedStaleUnread && (conv?.unreadCountFor(currentUid) ?: 0) > 0) {
                        clearedStaleUnread = true
                        launch {
                            chatRepository.clearUnreadCount(conversationId, currentUid)
                                .onFailure { clearedStaleUnread = false }
                        }
                    }
                } else {
                    // Screen off or app backgrounded while Chat is mounted -> mark DELIVERED only, never READ.
                    val toMarkDelivered = messages
                        .filter { msg ->
                            if (msg.isDeletedFor(currentUid)) return@filter false
                            if (msg.deletedForEveryone) return@filter false
                            if (msg.senderId == currentUid) return@filter false
                            if (msg.id in markedDeliveredMessageIds) return@filter false
                            if (isGroup) {
                                currentUid !in msg.deliveredBy && currentUid !in msg.readBy
                            } else {
                                msg.status == MessageStatus.SENT
                            }
                        }
                        .map { it.id }

                    if (toMarkDelivered.isNotEmpty()) {
                        markedDeliveredMessageIds.addAll(toMarkDelivered)
                        launch {
                            chatRepository.markMessagesAsDelivered(
                                conversationId = conversationId,
                                messageIds = toMarkDelivered,
                                currentUserId = currentUid,
                                isGroup = isGroup,
                            ).onFailure {
                                markedDeliveredMessageIds.removeAll(toMarkDelivered.toSet())
                            }
                        }
                    }
                }

                ChatUiData(
                    conversationId = conversationId,
                    conversation = conv,
                    currentUserId = currentUid,
                    isCurrentUserProActive = selfProfile?.isProActive() == true,
                    otherUser = resolvedOtherId?.let { users[it] },
                    otherUserId = resolvedOtherId,
                    memberDirectory = users,
                    messages = filterVisibleMessages(messages, currentUid),
                    groupRequests = requests,
                    isSending = sending,
                    sendError = error,
                )
            }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Could not load conversation.")
                }
                .collect { data ->
                    _uiState.value = UiState.Success(data)
                }
        }
    }

    private data class ChatStreams(
        val conversation: Conversation?,
        val messages: List<Message>,
        val requests: List<GroupPaymentRequest>,
        val selfProfile: UserProfile?,
    )

    companion object {
        internal fun filterVisibleMessages(
            messages: List<Message>,
            currentUserId: String,
            nowMillis: Long = System.currentTimeMillis(),
        ): List<Message> = filterNonExpired(messages, nowMillis)
            .filterNot { it.isDeletedFor(currentUserId) }

        internal fun filterNonExpired(messages: List<Message>, nowMillis: Long = System.currentTimeMillis()): List<Message> =
            messages.filter { msg ->
                val exp = msg.expiresAtMillis
                exp == null || exp > nowMillis
            }

        internal fun resolveOtherUserId(conversationId: String, currentUid: String): String? {
            if (conversationId.startsWith("grp_")) return null
            val parts = conversationId.split("_")
            if (parts.size != 2) return null
            return when (currentUid) {
                parts[0] -> parts[1]
                parts[1] -> parts[0]
                else -> null
            }
        }

        fun factory(
            conversationId: String,
            authRepository: AuthRepository,
            userRepository: UserRepository,
            chatRepository: ChatRepository,
            paymentRequestRepository: PaymentRequestRepository,
        ) = viewModelFactory {
            initializer {
                ChatViewModel(
                    conversationId = conversationId,
                    authRepository = authRepository,
                    userRepository = userRepository,
                    chatRepository = chatRepository,
                    paymentRequestRepository = paymentRequestRepository,
                )
            }
        }
    }
}
