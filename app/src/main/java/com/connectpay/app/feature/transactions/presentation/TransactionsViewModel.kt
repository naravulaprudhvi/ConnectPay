package com.connectpay.app.feature.transactions.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.transactions.domain.TransactionRepository
import com.connectpay.app.feature.transactions.domain.model.WalletTransaction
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

enum class TransactionFilter(val label: String) {
    ALL("All"),
    SENT("Sent"),
    RECEIVED("Received"),
}

data class TransactionsUiData(
    val currentUserId: String = "",
    val transactions: List<WalletTransaction> = emptyList(),
    val userDirectory: Map<String, UserProfile> = emptyMap(),
    val filter: TransactionFilter = TransactionFilter.ALL,
)

class TransactionsViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val transactionRepository: TransactionRepository,
) : ViewModel() {

    private val filterFlow = MutableStateFlow(TransactionFilter.ALL)

    private val _uiState = MutableStateFlow<UiState<TransactionsUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<TransactionsUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadTransactions()
    }

    fun retry() = loadTransactions()

    fun setFilter(filter: TransactionFilter) {
        filterFlow.value = filter
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadTransactions() {
        observeJob?.cancel()
        if (!authRepository.isFirebaseConfigured) {
            _uiState.value = UiState.Success(TransactionsUiData())
            return
        }

        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            authRepository.observeSessionState()
                .flatMapLatest { session ->
                    val uid = authRepository.currentUserId
                    if (session != SessionState.SignedIn || uid == null) {
                        flowOf(TransactionsUiData())
                    } else {
                        combine(
                            transactionRepository.observeTransactions(uid),
                            filterFlow,
                        ) { list, filter ->
                            val filtered = when (filter) {
                                TransactionFilter.ALL -> list
                                TransactionFilter.SENT -> list.filter { it.senderId == uid }
                                TransactionFilter.RECEIVED -> list.filter { it.receiverId == uid }
                            }
                            val neededIds = list.flatMap { listOf(it.senderId, it.receiverId) }.toSet()
                            val users = userRepository.getUsersByIds(neededIds)
                            TransactionsUiData(
                                currentUserId = uid,
                                transactions = filtered,
                                userDirectory = users,
                                filter = filter,
                            )
                        }
                    }
                }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load transactions.")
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
            transactionRepository: TransactionRepository,
        ) = viewModelFactory {
            initializer {
                TransactionsViewModel(authRepository, userRepository, transactionRepository)
            }
        }
    }
}
