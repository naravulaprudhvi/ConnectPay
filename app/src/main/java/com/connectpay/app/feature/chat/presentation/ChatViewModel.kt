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
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import com.connectpay.app.feature.home.domain.UserRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

data class ChatUiData(
    val conversationId: String,
    val currentUserId: String,
    val otherUser: UserProfile?,
    val otherUserId: String?,
    val messages: List<Message> = emptyList(),
    val isSending: Boolean = false,
    val sendError: String? = null,
)

class ChatViewModel(
    private val conversationId: String,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val chatRepository: ChatRepository,
) : ViewModel() {

    private val isSending = MutableStateFlow(false)
    private val sendError = MutableStateFlow<String?>(null)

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

    fun sendMessage(content: String, imageUri: Uri? = null, onSent: () -> Unit = {}) {
        val currentState = (_uiState.value as? UiState.Success)?.data ?: return
        val receiverId = currentState.otherUserId
        if (receiverId.isNullOrBlank()) {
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
            ).fold(
                onSuccess = {
                    isSending.value = false
                    onSent()
                },
                onFailure = { e ->
                    isSending.value = false
                    sendError.value = e.localizedMessage ?: "Failed to send message."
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

        val otherUid = resolveOtherUserId(conversationId, currentUid)
        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            val otherUserFlow = if (otherUid != null) {
                userRepository.observeUser(otherUid)
            } else {
                flowOf(null)
            }

            combine(
                chatRepository.observeMessages(conversationId),
                otherUserFlow,
                isSending,
                sendError,
            ) { messages, otherUser, sending, error ->
                val resolvedOtherId = otherUid
                    ?: messages.firstOrNull { it.senderId != currentUid }?.senderId
                    ?: messages.firstOrNull { it.receiverId != currentUid }?.receiverId

                val hasUnreadIncoming = messages.any {
                    it.receiverId == currentUid && it.status != MessageStatus.READ
                }
                if (hasUnreadIncoming) {
                    launch { chatRepository.markConversationRead(conversationId, currentUid) }
                }

                ChatUiData(
                    conversationId = conversationId,
                    currentUserId = currentUid,
                    otherUser = otherUser,
                    otherUserId = resolvedOtherId,
                    messages = filterNonExpired(messages),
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

    companion object {
        internal fun filterNonExpired(messages: List<Message>, nowMillis: Long = System.currentTimeMillis()): List<Message> =
            messages.filter { msg ->
                val exp = msg.expiresAtMillis
                exp == null || exp > nowMillis
            }

        internal fun resolveOtherUserId(conversationId: String, currentUid: String): String? {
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
        ) = viewModelFactory {
            initializer {
                ChatViewModel(
                    conversationId = conversationId,
                    authRepository = authRepository,
                    userRepository = userRepository,
                    chatRepository = chatRepository,
                )
            }
        }
    }
}
