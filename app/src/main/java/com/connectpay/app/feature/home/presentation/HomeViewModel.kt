package com.connectpay.app.feature.home.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.home.domain.model.HomeDashboard
import com.connectpay.app.feature.notifications.domain.NotificationRepository
import com.connectpay.app.feature.transactions.domain.TransactionRepository
import com.connectpay.app.feature.wallet.domain.WalletRepository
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

class HomeViewModel(
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val chatRepository: ChatRepository,
    private val walletRepository: WalletRepository,
    private val transactionRepository: TransactionRepository,
    private val notificationRepository: NotificationRepository,
) : ViewModel() {

    private val isInitializingWallet = MutableStateFlow(false)
    private val walletInitError = MutableStateFlow<String?>(null)
    private var initAttemptedUid: String? = null

    private val _uiState = MutableStateFlow<UiState<HomeDashboard>>(UiState.Loading)
    val uiState: StateFlow<UiState<HomeDashboard>> = _uiState.asStateFlow()

    private var observeJob: Job? = null

    init {
        loadDashboard()
    }

    fun retry() {
        initAttemptedUid = null
        loadDashboard()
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
                    walletInitError.value = friendlyWalletInitError(e)
                },
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun loadDashboard() {
        observeJob?.cancel()
        if (!authRepository.isFirebaseConfigured) {
            _uiState.value = UiState.Success(HomeDashboard(isPreviewMode = true))
            return
        }

        _uiState.value = UiState.Loading
        observeJob = viewModelScope.launch {
            authRepository.observeSessionState()
                .flatMapLatest { session ->
                    val uid = authRepository.currentUserId
                    if (session != SessionState.SignedIn || uid == null) {
                        flowOf(HomeDashboard())
                    } else {
                        if (initAttemptedUid != uid) {
                            initAttemptedUid = uid
                            triggerWalletInit(uid)
                        }
                        val dataFlow = combine(
                            authRepository.observeCurrentUserProfile(),
                            walletRepository.observeWallet(uid),
                            chatRepository.observeConversations(uid),
                            transactionRepository.observeTransactions(uid),
                            notificationRepository.observeNotifications(uid),
                        ) { profile, wallet, conversations, transactions, notifications ->
                            val neededIds = buildSet {
                                conversations.forEach { conv ->
                                    conv.participantIds.filter { it != uid }.forEach(::add)
                                }
                                transactions.take(5).forEach { tx ->
                                    add(tx.senderId)
                                    add(tx.receiverId)
                                }
                            }
                            val users = userRepository.getUsersByIds(neededIds)
                            val totalUnreadChats = conversations.sumOf { it.unreadCountFor(uid) }
                            val displayConversations = conversations
                                .sortedWith(
                                    compareByDescending<com.connectpay.app.feature.chat.domain.model.Conversation> {
                                        it.unreadCountFor(uid) > 0
                                    }.thenByDescending { it.updatedAtMillis ?: 0L },
                                )
                                .take(10)
                            HomeDashboard(
                                currentUser = profile,
                                recentConversations = displayConversations,
                                wallet = wallet,
                                recentTransactions = transactions.take(5),
                                userDirectory = users,
                                unreadNotificationCount = notifications.count { !it.isRead },
                                totalUnreadChatMessages = totalUnreadChats,
                                isPreviewMode = false,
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
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load dashboard.")
                }
                .collect { dashboard ->
                    _uiState.value = UiState.Success(dashboard)
                }
        }
    }

    private fun friendlyWalletInitError(e: Throwable): String {
        val raw = e.message ?: e.localizedMessage ?: ""
        return when {
            raw.contains("NOT_FOUND", ignoreCase = true) ||
                raw.contains("404", ignoreCase = true) ||
                raw.contains("not configured", ignoreCase = true) ->
                "Wallet initialization backend is unreachable. Verify NOTIFICATION_BACKEND_URL or Firebase Cloud Functions deployment."
            else -> e.localizedMessage ?: "Failed to initialize demo wallet."
        }
    }

    companion object {
        fun factory(
            authRepository: AuthRepository,
            userRepository: UserRepository,
            chatRepository: ChatRepository,
            walletRepository: WalletRepository,
            transactionRepository: TransactionRepository,
            notificationRepository: NotificationRepository,
        ) = viewModelFactory {
            initializer {
                HomeViewModel(
                    authRepository = authRepository,
                    userRepository = userRepository,
                    chatRepository = chatRepository,
                    walletRepository = walletRepository,
                    transactionRepository = transactionRepository,
                    notificationRepository = notificationRepository,
                )
            }
        }
    }
}
