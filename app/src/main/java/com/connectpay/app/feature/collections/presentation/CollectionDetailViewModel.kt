package com.connectpay.app.feature.collections.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.collections.domain.model.CollectionContribution
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.collections.domain.model.GroupCollection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

data class CollectionDetailUiData(
    val collection: GroupCollection,
    val currentUserId: String,
    val isCreator: Boolean,
    val contributions: List<CollectionContribution> = emptyList(),
    val canContribute: Boolean = false,
    val actionError: String? = null,
    val isCancelling: Boolean = false,
)

class CollectionDetailViewModel(
    private val collectionId: String,
    private val authRepository: AuthRepository,
    private val collectionRepository: GroupCollectionRepository,
) : ViewModel() {

    private val isCancelling = MutableStateFlow(false)
    private val actionError = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow<UiState<CollectionDetailUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<CollectionDetailUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadDetail()
    }

    fun retry() = loadDetail()

    fun cancelCollection() {
        viewModelScope.launch {
            isCancelling.value = true
            actionError.value = null
            collectionRepository.cancelCollection(collectionId).fold(
                onSuccess = { isCancelling.value = false },
                onFailure = { e ->
                    isCancelling.value = false
                    actionError.value = e.localizedMessage ?: "Failed to cancel collection."
                },
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadDetail() {
        observeJob?.cancel()
        val uid = authRepository.currentUserId
        if (!authRepository.isFirebaseConfigured || uid == null) {
            _uiState.value = UiState.Error("Sign in to view this Group Collection.")
            return
        }

        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            val collectionFlow = collectionRepository.observeCollection(collectionId)
            val contributionsFlow = collectionFlow.flatMapLatest { col ->
                if (col == null) {
                    flowOf(emptyList())
                } else {
                    collectionRepository.observeContributions(
                        collectionId = collectionId,
                        currentUserId = uid,
                        isCreator = col.creatorId == uid,
                    ).catch { emit(emptyList()) }
                }
            }

            combine(
                collectionFlow,
                contributionsFlow,
                isCancelling,
                actionError,
            ) { col, contributions, cancelling, err ->
                if (col == null) {
                    null
                } else {
                    val isCreator = col.creatorId == uid
                    val effectiveStatus = col.effectiveStatus()
                    val alreadyContributed = contributions.any { it.contributorId == uid }
                    val canPay = !isCreator &&
                        effectiveStatus == CollectionStatus.ACTIVE &&
                        (col.allowMultipleContributions || !alreadyContributed)
                    CollectionDetailUiData(
                        collection = col,
                        currentUserId = uid,
                        isCreator = isCreator,
                        contributions = contributions,
                        canContribute = canPay,
                        actionError = err,
                        isCancelling = cancelling,
                    )
                }
            }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Could not load Group Collection.")
                }
                .collect { detail ->
                    _uiState.value = if (detail == null) {
                        UiState.Error("Group Collection not found or access denied.")
                    } else {
                        UiState.Success(detail)
                    }
                }
        }
    }

    companion object {
        fun factory(
            collectionId: String,
            authRepository: AuthRepository,
            collectionRepository: GroupCollectionRepository,
        ) = viewModelFactory {
            initializer {
                CollectionDetailViewModel(
                    collectionId = collectionId,
                    authRepository = authRepository,
                    collectionRepository = collectionRepository,
                )
            }
        }
    }
}
