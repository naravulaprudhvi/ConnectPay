package com.connectpay.app.feature.requests.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.requests.domain.model.RequestMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CreateGroupRequestUiState(
    val isLoading: Boolean = true,
    val groupTitle: String = "Group Chat",
    val members: List<UserProfile> = emptyList(),
    val selectedMemberIds: Set<String> = emptySet(),
    val description: String = "",
    val totalAmountInput: String = "",
    val mode: RequestMode = RequestMode.EQUAL_SPLIT,
    val equalSplitPreview: Map<String, Long> = emptyMap(),
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
)

class CreateGroupRequestViewModel(
    private val conversationId: String,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val chatRepository: ChatRepository,
    private val paymentRequestRepository: PaymentRequestRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateGroupRequestUiState())
    val uiState: StateFlow<CreateGroupRequestUiState> = _uiState.asStateFlow()

    init {
        loadGroupMembers()
    }

    private fun loadGroupMembers() {
        val currentUid = authRepository.currentUserId ?: return
        viewModelScope.launch {
            val conv = chatRepository.observeConversation(conversationId).first()
            if (conv == null) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Group conversation not found.") }
                return@launch
            }
            val memberIds = conv.participantIds.filter { it != currentUid }.toSet()
            val users = userRepository.getUsersByIds(memberIds)
            val memberList = memberIds.map { uid ->
                users[uid] ?: UserProfile(uid = uid, username = "Member", email = "")
            }.sortedBy { it.username.lowercase() }

            _uiState.update {
                val selected = memberList.map { m -> m.uid }.toSet()
                it.copy(
                    isLoading = false,
                    groupTitle = conv.title ?: "Group Chat",
                    members = memberList,
                    selectedMemberIds = selected,
                )
            }
        }
    }

    fun toggleMember(uid: String) {
        _uiState.update { state ->
            val updated = if (uid in state.selectedMemberIds) {
                state.selectedMemberIds - uid
            } else {
                state.selectedMemberIds + uid
            }
            recomputePreview(state.copy(selectedMemberIds = updated, errorMessage = null))
        }
    }

    fun updateDescription(value: String) {
        _uiState.update { it.copy(description = value, errorMessage = null) }
    }

    fun updateTotalAmount(value: String) {
        _uiState.update { state ->
            recomputePreview(state.copy(totalAmountInput = value, errorMessage = null))
        }
    }

    fun setMode(mode: RequestMode) {
        _uiState.update { state ->
            recomputePreview(state.copy(mode = mode, errorMessage = null))
        }
    }

    fun submit(onCreated: (requestId: String) -> Unit) {
        val state = _uiState.value
        val cleanDesc = state.description.trim()
        val totalMinor = MoneyFormatter.parseToMinorUnits(state.totalAmountInput)
        val participants = state.members.map { it.uid }.filter { it in state.selectedMemberIds }

        val err = when {
            participants.isEmpty() -> "Select at least one group member."
            cleanDesc.length !in 2..120 -> "Enter a payment description (2-120 characters)."
            totalMinor == null -> "Enter a valid positive amount in ₹."
            state.mode == RequestMode.EQUAL_SPLIT && totalMinor < participants.size ->
                "Total amount is too small to split among ${participants.size} members."
            else -> null
        }
        if (err != null) {
            _uiState.update { it.copy(errorMessage = err) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
            paymentRequestRepository.createGroupPaymentRequest(
                conversationId = conversationId,
                description = cleanDesc,
                mode = state.mode,
                totalAmountMinor = totalMinor!!,
                participantIds = participants,
            ).fold(
                onSuccess = { reqId ->
                    _uiState.update { it.copy(isSubmitting = false) }
                    onCreated(reqId)
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = e.localizedMessage ?: "Failed to create payment request.",
                        )
                    }
                },
            )
        }
    }

    private fun recomputePreview(state: CreateGroupRequestUiState): CreateGroupRequestUiState {
        val totalMinor = MoneyFormatter.parseToMinorUnits(state.totalAmountInput) ?: 0L
        val selectedOrdered = state.members.map { it.uid }.filter { it in state.selectedMemberIds }
        val preview = if (state.mode == RequestMode.EQUAL_SPLIT && totalMinor > 0L) {
            QrCodeHelper.previewEqualSplit(totalMinor, selectedOrdered)
        } else {
            emptyMap()
        }
        return state.copy(equalSplitPreview = preview)
    }

    companion object {
        fun factory(
            conversationId: String,
            authRepository: AuthRepository,
            userRepository: UserRepository,
            chatRepository: ChatRepository,
            paymentRequestRepository: PaymentRequestRepository,
        ) = viewModelFactory {
            initializer {
                CreateGroupRequestViewModel(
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
