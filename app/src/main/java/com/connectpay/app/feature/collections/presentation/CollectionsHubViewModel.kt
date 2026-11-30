package com.connectpay.app.feature.collections.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.collections.domain.model.GroupCollection
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.feature.requests.data.ScannedQrTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

enum class CollectionFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    COMPLETED("Completed"),
    CLOSED("Closed"),
}

data class CollectionsHubUiData(
    val currentUserId: String = "",
    val collections: List<GroupCollection> = emptyList(),
    val filter: CollectionFilter = CollectionFilter.ALL,
    val lookupInput: String = "",
    val isLookingUp: Boolean = false,
    val lookupError: String? = null,
)

class CollectionsHubViewModel(
    private val authRepository: AuthRepository,
    private val collectionRepository: GroupCollectionRepository,
) : ViewModel() {

    private val filter = MutableStateFlow(CollectionFilter.ALL)
    private val lookupInput = MutableStateFlow("")
    private val isLookingUp = MutableStateFlow(false)
    private val lookupError = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow<UiState<CollectionsHubUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<CollectionsHubUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadCollections()
    }

    fun retry() = loadCollections()

    fun setFilter(selected: CollectionFilter) {
        filter.value = selected
    }

    fun updateLookupInput(value: String) {
        lookupInput.value = value
        lookupError.value = null
    }

    fun openByLinkOrId(onFound: (collectionId: String, qrToken: String?, canContribute: Boolean) -> Unit) {
        val raw = lookupInput.value.trim()
        val parsed = QrCodeHelper.parseQrTarget(raw)
        val collectionId: String
        val qrToken: String?
        when (parsed) {
            is ScannedQrTarget.Collection -> {
                collectionId = parsed.collectionId
                qrToken = parsed.qrToken
            }
            is ScannedQrTarget.GroupRequest -> {
                collectionId = parsed.requestId
                qrToken = null
            }
            else -> {
                lookupError.value = "Enter a valid ConnectPay collection link or ID."
                return
            }
        }

        viewModelScope.launch {
            isLookingUp.value = true
            lookupError.value = null
            collectionRepository.getCollectionDetails(raw).fold(
                onSuccess = { details ->
                    isLookingUp.value = false
                    lookupInput.value = ""
                    onFound(details.collection.id, qrToken, details.canContribute)
                },
                onFailure = { e ->
                    isLookingUp.value = false
                    lookupError.value = e.localizedMessage ?: "Collection not found or inaccessible."
                },
            )
        }
    }

    private fun loadCollections() {
        observeJob?.cancel()
        val uid = authRepository.currentUserId
        if (!authRepository.isFirebaseConfigured || uid == null) {
            _uiState.value = UiState.Success(CollectionsHubUiData())
            return
        }
        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            combine(
                collectionRepository.observeMyCollections(uid),
                filter,
                lookupInput,
                isLookingUp,
                lookupError,
            ) { list, activeFilter, query, busy, err ->
                val filtered = when (activeFilter) {
                    CollectionFilter.ALL -> list
                    CollectionFilter.ACTIVE -> list.filter { it.effectiveStatus() == CollectionStatus.ACTIVE }
                    CollectionFilter.COMPLETED -> list.filter { it.effectiveStatus() == CollectionStatus.COMPLETED }
                    CollectionFilter.CLOSED -> list.filter {
                        val s = it.effectiveStatus()
                        s == CollectionStatus.EXPIRED || s == CollectionStatus.CANCELLED
                    }
                }
                CollectionsHubUiData(
                    currentUserId = uid,
                    collections = filtered,
                    filter = activeFilter,
                    lookupInput = query,
                    isLookingUp = busy,
                    lookupError = err,
                )
            }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load collections.")
                }
                .collect { data ->
                    _uiState.value = UiState.Success(data)
                }
        }
    }

    companion object {
        fun factory(
            authRepository: AuthRepository,
            collectionRepository: GroupCollectionRepository,
        ) = viewModelFactory {
            initializer { CollectionsHubViewModel(authRepository, collectionRepository) }
        }
    }
}
