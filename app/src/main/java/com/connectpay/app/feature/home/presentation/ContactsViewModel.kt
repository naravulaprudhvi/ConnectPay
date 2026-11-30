package com.connectpay.app.feature.home.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.ConversationType
import com.connectpay.app.feature.home.domain.UserRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

data class ContactsUiData(
    val users: List<UserProfile> = emptyList(),
    val query: String = "",
    val isSearchingUser: Boolean = false,
    val exactSearchMatch: UserProfile? = null,
    val searchNotFound: Boolean = false,
    val searchError: String? = null,
    val unreadByUserId: Map<String, Int> = emptyMap(),
    val totalUnreadChatMessages: Int = 0,
    val openingChatUserId: String? = null,
    val isCreatingGroup: Boolean = false,
    val actionError: String? = null,
)

private data class SearchState(
    val isSearching: Boolean = false,
    val match: UserProfile? = null,
    val notFound: Boolean = false,
    val error: String? = null,
)

class ContactsViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val chatRepository: ChatRepository,
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val searchState = MutableStateFlow(SearchState())
    private val openingUserId = MutableStateFlow<String?>(null)
    private val creatingGroup = MutableStateFlow(false)
    private val actionError = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow<UiState<ContactsUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<ContactsUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null
    private var searchJob: Job? = null

    init {
        loadUsers()
    }

    fun retry() = loadUsers()

    fun updateQuery(query: String) {
        searchQuery.value = query
        searchJob?.cancel()
        searchState.value = SearchState()
        val clean = query.trim()
        if (clean.length >= 3) {
            searchJob = viewModelScope.launch {
                delay(450L)
                executeExactLookup(clean)
            }
        }
    }

    fun searchExactUser() {
        val clean = searchQuery.value.trim()
        if (clean.length < 2) {
            searchState.value = SearchState(error = "Enter an exact username or email address.")
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            executeExactLookup(clean)
        }
    }

    private suspend fun executeExactLookup(cleanQuery: String) {
        val currentUid = authRepository.currentUserId
        if (!authRepository.isFirebaseConfigured || currentUid == null) {
            searchState.value = SearchState(error = "Sign in to search ConnectPay users.")
            return
        }
        searchState.value = SearchState(isSearching = true)
        userRepository.searchUserByExactIdentifier(cleanQuery, excludeUid = currentUid).fold(
            onSuccess = { matched ->
                searchState.value = if (matched != null) {
                    SearchState(match = matched)
                } else {
                    SearchState(notFound = true)
                }
            },
            onFailure = { err ->
                searchState.value = SearchState(
                    error = friendlySearchError(err),
                )
            },
        )
    }

    private fun friendlySearchError(err: Throwable): String {
        val raw = err.message ?: err.localizedMessage ?: ""
        return when {
            raw.contains("NOT_FOUND", ignoreCase = true) ||
                raw.contains("404", ignoreCase = true) ||
                raw.contains("not configured", ignoreCase = true) ->
                "User search backend is unavailable. Configure NOTIFICATION_BACKEND_URL or deploy Cloud Functions."
            raw.contains("429", ignoreCase = true) || raw.contains("wait a minute", ignoreCase = true) ->
                "Too many search attempts. Please wait a minute and try again."
            else -> err.localizedMessage ?: "User search failed. Please try again."
        }
    }

    fun clearActionError() {
        actionError.value = null
    }

    fun openChatWith(user: UserProfile, onOpened: (String) -> Unit) {
        val currentUid = authRepository.currentUserId
        if (currentUid == null) {
            actionError.value = "Sign in to start a real-time chat."
            return
        }
        viewModelScope.launch {
            openingUserId.value = user.uid
            actionError.value = null
            chatRepository.getOrCreateConversation(currentUid, user.uid).fold(
                onSuccess = { cid ->
                    openingUserId.value = null
                    onOpened(cid)
                },
                onFailure = { e ->
                    openingUserId.value = null
                    actionError.value = e.localizedMessage ?: "Could not open chat."
                },
            )
        }
    }

    fun createGroup(title: String, memberIds: List<String>, onCreated: (String) -> Unit) {
        val currentUid = authRepository.currentUserId
        if (currentUid == null) {
            actionError.value = "Sign in to create a group."
            return
        }
        if (title.trim().length < 2) {
            actionError.value = "Group name must be at least 2 characters."
            return
        }
        if (memberIds.isEmpty()) {
            actionError.value = "Select at least one contact for the group."
            return
        }
        viewModelScope.launch {
            creatingGroup.value = true
            actionError.value = null
            chatRepository.createGroupConversation(title, currentUid, memberIds).fold(
                onSuccess = { gid ->
                    creatingGroup.value = false
                    onCreated(gid)
                },
                onFailure = { e ->
                    creatingGroup.value = false
                    actionError.value = e.localizedMessage ?: "Failed to create group."
                },
            )
        }
    }

    private fun loadUsers() {
        observeJob?.cancel()
        val currentUid = authRepository.currentUserId
        if (!authRepository.isFirebaseConfigured || currentUid == null) {
            _uiState.value = UiState.Success(ContactsUiData())
            return
        }
        _uiState.value = UiState.Loading
        val contactsAndConvsFlow = chatRepository.observeConversations(currentUid).map { conversations ->
            val knownIds = conversations
                .flatMap { it.participantIds }
                .filter { it != currentUid && it.isNotBlank() }
                .toSet()
            val profiles = userRepository.getUsersByIds(knownIds)
            val knownUsers = knownIds
                .mapNotNull { profiles[it] }
                .map { it.copy(email = "") }
                .sortedBy { it.username.lowercase(Locale.US) }
            knownUsers to conversations
        }
        val queryAndSearchFlow = combine(searchQuery, searchState) { query, search -> query to search }
        val actionUiFlow = combine(openingUserId, creatingGroup, actionError) { openingId, isGroupBusy, err ->
            Triple(openingId, isGroupBusy, err)
        }

        observeJob = viewModelScope.launch {
            combine(
                contactsAndConvsFlow,
                queryAndSearchFlow,
                actionUiFlow,
            ) { (users, conversations), (query, search), (openingId, isGroupBusy, err) ->
                val clean = query.trim().lowercase(Locale.US)
                val filtered = if (clean.isEmpty()) {
                    users
                } else {
                    users.filter {
                        it.username.lowercase(Locale.US).contains(clean)
                    }
                }
                val unreadByUser = mutableMapOf<String, Int>()
                var totalUnread = 0
                for (conv in conversations) {
                    val count = conv.unreadCountFor(currentUid)
                    totalUnread += count
                    if (conv.type == ConversationType.DIRECT && count > 0) {
                        val otherUid = conv.participantIds.firstOrNull { it != currentUid }
                        if (!otherUid.isNullOrBlank()) {
                            unreadByUser[otherUid] = (unreadByUser[otherUid] ?: 0) + count
                        }
                    }
                }
                ContactsUiData(
                    users = filtered,
                    query = query,
                    isSearchingUser = search.isSearching,
                    exactSearchMatch = search.match,
                    searchNotFound = search.notFound,
                    searchError = search.error,
                    unreadByUserId = unreadByUser,
                    totalUnreadChatMessages = totalUnread,
                    openingChatUserId = openingId,
                    isCreatingGroup = isGroupBusy,
                    actionError = err,
                )
            }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load contacts.")
                }
                .collect { data ->
                    _uiState.value = UiState.Success(data)
                }
        }
    }

    companion object {
        fun factory(
            authRepository: AuthRepository,
            userRepository: UserRepository,
            chatRepository: ChatRepository,
        ) = viewModelFactory {
            initializer { ContactsViewModel(authRepository, userRepository, chatRepository) }
        }
    }
}
