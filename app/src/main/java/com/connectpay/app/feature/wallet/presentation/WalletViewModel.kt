package com.connectpay.app.feature.wallet.presentation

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
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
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

data class WalletUiData(
    val currentUserId: String = "",
    val wallet: Wallet? = null,
    val isInitializingWallet: Boolean = false,
    val walletInitError: String? = null,
    val recentTransactions: List<WalletTransaction> = emptyList(),
    val userDirectory: Map<String, UserProfile> = emptyMap(),
    val isPreviewMode: Boolean = false,
)

class WalletViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val walletRepository: WalletRepository,
    private val transactionRepository: TransactionRepository,
) : ViewModel() {

    private val isInitializingWallet = MutableStateFlow(false)
    private val walletInitError = MutableStateFlow<String?>(null)
    private var initAttemptedUid: String? = null

    private val _uiState = MutableStateFlow<UiState<WalletUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<WalletUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadWallet()
    }

    fun retry() {
        initAttemptedUid = null
        loadWallet()
    }

    fun retryWalletInitialization() {
        val uid = authRepository.currentUserId ?: return
        triggerWalletInit(uid)
    }

    private fun triggerWalletInit(uid: String) {
        if (isInitializingWallet.value) return
        viewModelScope.launch {
            isInitializingWallet.value = true
            walletInitError.value = null
            walletRepository.ensureWallet().fold(
                onSuccess = {
                    isInitializingWallet.value = false
                },
                onFailure = { e ->
                    isInitializingWallet.value = false
                    val raw = e.message ?: e.localizedMessage ?: ""
                    walletInitError.value = if (raw.contains("NOT_FOUND", ignoreCase = true) ||
                        raw.contains("404", ignoreCase = true) ||
                        raw.contains("not configured", ignoreCase = true)
                    ) {
                        "Wallet backend endpoint is unreachable. Verify NOTIFICATION_BACKEND_URL or Firebase Cloud Functions deployment."
                    } else {
                        e.localizedMessage ?: "Failed to initialize demo wallet."
                    }
                },
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadWallet() {
        observeJob?.cancel()
        if (!authRepository.isFirebaseConfigured) {
            _uiState.value = UiState.Success(WalletUiData(isPreviewMode = true))
            return
        }

        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            authRepository.observeSessionState()
                .flatMapLatest { session ->
                    val uid = authRepository.currentUserId
                    if (session != SessionState.SignedIn || uid == null) {
                        flowOf(WalletUiData())
                    } else {
                        if (initAttemptedUid != uid) {
                            initAttemptedUid = uid
                            triggerWalletInit(uid)
                        }
                        val dataFlow = combine(
                            walletRepository.observeWallet(uid),
                            transactionRepository.observeTransactions(uid),
                        ) { wallet, transactions ->
                            val ids = transactions.take(8).flatMap { listOf(it.senderId, it.receiverId) }.toSet()
                            val users = userRepository.getUsersByIds(ids)
                            WalletUiData(
                                currentUserId = uid,
                                wallet = wallet,
                                recentTransactions = transactions.take(5),
                                userDirectory = users,
                            )
                        }
                        combine(
                            dataFlow,
                            isInitializingWallet,
                            walletInitError,
                        ) { base, initializing, initErr ->
                            base.copy(
                                isInitializingWallet = base.wallet == null && initializing,
                                walletInitError = if (base.wallet == null) initErr else null,
                            )
                        }
                    }
                }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load wallet.")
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
            walletRepository: WalletRepository,
            transactionRepository: TransactionRepository,
        ) = viewModelFactory {
            initializer {
                WalletViewModel(
                    authRepository = authRepository,
                    userRepository = userRepository,
                    walletRepository = walletRepository,
                    transactionRepository = transactionRepository,
                )
            }
        }
    }
}
