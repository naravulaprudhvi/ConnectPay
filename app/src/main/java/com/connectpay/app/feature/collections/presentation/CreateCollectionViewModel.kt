package com.connectpay.app.feature.collections.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.collections.domain.model.CollectionVisibility
import com.connectpay.app.feature.collections.domain.model.ContributorPrivacy
import com.connectpay.app.feature.home.domain.UserRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DeadlinePreset(val label: String, val durationMillis: Long) {
    ONE_HOUR("1 Hour", 60L * 60L * 1000L),
    TWENTY_FOUR_HOURS("24 Hours", 24L * 60L * 60L * 1000L),
    THREE_DAYS("3 Days", 3L * 24L * 60L * 60L * 1000L),
    SEVEN_DAYS("7 Days", 7L * 24L * 60L * 60L * 1000L),
    THIRTY_DAYS("30 Days", 30L * 24L * 60L * 60L * 1000L),
}

data class CreateCollectionUiState(
    val title: String = "",
    val description: String = "",
    val category: String = "Trip",
    val targetAmountInput: String = "",
    val suggestedAmountInput: String = "",
    val deadlinePreset: DeadlinePreset = DeadlinePreset.SEVEN_DAYS,
    val visibility: CollectionVisibility = CollectionVisibility.OPEN_LINK,
    val hideContributorNamesFromOthers: Boolean = true,
    val preventDuplicateContributions: Boolean = true,
    val knownContacts: List<UserProfile> = emptyList(),
    val selectedMemberIds: Set<String> = emptySet(),
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
)

class CreateCollectionViewModel(
    private val conversationId: String?,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val chatRepository: ChatRepository,
    private val collectionRepository: GroupCollectionRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CreateCollectionUiState())
    val uiState: StateFlow<CreateCollectionUiState> = _uiState.asStateFlow()

    init {
        loadContacts()
    }

    private fun loadContacts() {
        val currentUid = authRepository.currentUserId ?: return
        viewModelScope.launch {
            val conversations = runCatching { chatRepository.observeConversations(currentUid).first() }
                .getOrDefault(emptyList())
            val memberIds = conversations
                .flatMap { it.participantIds }
                .filter { it != currentUid && it.isNotBlank() }
                .toSet()
            val profiles = userRepository.getUsersByIds(memberIds)
                .values
                .map { it.copy(email = "") }
                .sortedBy { it.username.lowercase() }

            val preselected = if (!conversationId.isNullOrBlank()) {
                conversations.firstOrNull { it.id == conversationId }
                    ?.participantIds
                    ?.filter { it != currentUid }
                    ?.toSet()
                    .orEmpty()
            } else {
                emptySet()
            }

            _uiState.update {
                it.copy(
                    knownContacts = profiles,
                    selectedMemberIds = preselected,
                )
            }
        }
    }

    fun updateTitle(value: String) = _uiState.update { it.copy(title = value.take(80), errorMessage = null) }
    fun updateDescription(value: String) = _uiState.update { it.copy(description = value.take(300), errorMessage = null) }
    fun updateCategory(value: String) = _uiState.update { it.copy(category = value, errorMessage = null) }
    fun updateTargetAmount(value: String) = _uiState.update { it.copy(targetAmountInput = value, errorMessage = null) }
    fun updateSuggestedAmount(value: String) = _uiState.update { it.copy(suggestedAmountInput = value, errorMessage = null) }
    fun selectDeadline(preset: DeadlinePreset) = _uiState.update { it.copy(deadlinePreset = preset, errorMessage = null) }
    fun selectVisibility(visibility: CollectionVisibility) = _uiState.update { it.copy(visibility = visibility, errorMessage = null) }
    fun togglePrivacy(hideNames: Boolean) = _uiState.update { it.copy(hideContributorNamesFromOthers = hideNames) }
    fun togglePreventDuplicate(prevent: Boolean) = _uiState.update { it.copy(preventDuplicateContributions = prevent) }

    fun toggleMember(uid: String) {
        _uiState.update { state ->
            val updated = if (uid in state.selectedMemberIds) {
                state.selectedMemberIds - uid
            } else {
                state.selectedMemberIds + uid
            }
            state.copy(selectedMemberIds = updated, errorMessage = null)
        }
    }

    fun submit(onCreated: (collectionId: String) -> Unit) {
        val state = _uiState.value
        val title = state.title.trim()
        val description = state.description.trim()
        val targetMinor = MoneyFormatter.parseToMinorUnits(state.targetAmountInput)
        val suggestedMinor = if (state.suggestedAmountInput.isBlank()) {
            null
        } else {
            MoneyFormatter.parseToMinorUnits(state.suggestedAmountInput)
        }

        val err = when {
            title.length !in 2..80 -> "Enter a collection title (2–80 characters)."
            description.length !in 2..300 -> "Enter a description (2–300 characters)."
            targetMinor == null || targetMinor <= 0L -> "Enter a valid target amount in ₹."
            state.suggestedAmountInput.isNotBlank() && (suggestedMinor == null || suggestedMinor <= 0L) ->
                "Enter a valid positive suggested contribution or leave it blank."
            suggestedMinor != null && suggestedMinor > targetMinor ->
                "Suggested contribution cannot exceed the target amount."
            state.visibility == CollectionVisibility.INVITED_ONLY && state.selectedMemberIds.isEmpty() ->
                "Select at least one invited member for an Invited Only collection."
            else -> null
        }
        if (err != null) {
            _uiState.update { it.copy(errorMessage = err) }
            return
        }

        val expiresAtMillis = System.currentTimeMillis() + state.deadlinePreset.durationMillis
        val contributorPrivacy = if (state.hideContributorNamesFromOthers) {
            ContributorPrivacy.CREATOR_ONLY
        } else {
            ContributorPrivacy.PUBLIC_FIRST_NAME
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, errorMessage = null) }
            collectionRepository.createCollection(
                title = title,
                description = description,
                category = state.category,
                targetAmountMinor = targetMinor!!,
                suggestedAmountMinor = suggestedMinor,
                expiresAtMillis = expiresAtMillis,
                visibility = state.visibility,
                contributorPrivacy = contributorPrivacy,
                allowMultipleContributions = !state.preventDuplicateContributions,
                conversationId = conversationId,
                invitedMemberIds = state.selectedMemberIds.toList(),
            ).fold(
                onSuccess = { res ->
                    _uiState.update { it.copy(isSubmitting = false) }
                    onCreated(res.collectionId)
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = e.localizedMessage ?: "Failed to create Group Collection.",
                        )
                    }
                },
            )
        }
    }

    companion object {
        val CATEGORIES = listOf("Trip", "Event", "Donation", "Birthday", "Charity", "Community", "General")

        fun factory(
            conversationId: String?,
            authRepository: AuthRepository,
            userRepository: UserRepository,
            chatRepository: ChatRepository,
            collectionRepository: GroupCollectionRepository,
        ) = viewModelFactory {
            initializer {
                CreateCollectionViewModel(
                    conversationId = conversationId,
                    authRepository = authRepository,
                    userRepository = userRepository,
                    chatRepository = chatRepository,
                    collectionRepository = collectionRepository,
                )
            }
        }
    }
}
