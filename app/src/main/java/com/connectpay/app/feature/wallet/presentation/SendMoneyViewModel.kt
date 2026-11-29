package com.connectpay.app.feature.wallet.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.home.domain.UserRepository
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class SendMoneyReceipt(
    val transactionId: String,
    val recipient: UserProfile,
    val amountMinor: Long,
)

data class SendMoneyUiState(
    val isLoadingInitial: Boolean = true,
    val wallet: Wallet? = null,
    val contacts: List<UserProfile> = emptyList(),
    val selectedRecipient: UserProfile? = null,
    val amountInput: String = "",
    val idempotencyKey: String = UUID.randomUUID().toString(),
    val isSubmitting: Boolean = false,
    val showConfirmDialog: Boolean = false,
    val recipientError: String? = null,
    val amountError: String? = null,
    val submitError: String? = null,
    val receipt: SendMoneyReceipt? = null,
)

class SendMoneyViewModel(
    private val preselectedReceiverId: String?,
    private val authRepository: AuthRepository,
    private val userRepository: UserRepository,
    private val walletRepository: WalletRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SendMoneyUiState())
    val uiState: StateFlow<SendMoneyUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    private fun loadData() {
        val uid = authRepository.currentUserId
        if (!authRepository.isFirebaseConfigured || uid == null) {
            _uiState.update { it.copy(isLoadingInitial = false) }
            return
        }

        viewModelScope.launch {
            walletRepository.ensureWallet()
        }
        viewModelScope.launch {
            walletRepository.observeWallet(uid).collect { wallet ->
                _uiState.update { it.copy(wallet = wallet, isLoadingInitial = false) }
            }
        }
        viewModelScope.launch {
            userRepository.observeRegisteredUsers(excludeUid = uid).collect { users ->
                _uiState.update { state ->
                    val preselected = if (state.selectedRecipient == null && !preselectedReceiverId.isNullOrBlank()) {
                        users.firstOrNull { it.uid == preselectedReceiverId }
                    } else {
                        state.selectedRecipient
                    }
                    state.copy(
                        contacts = users,
                        selectedRecipient = preselected,
                        isLoadingInitial = false,
                    )
                }
            }
        }
    }

    fun selectRecipient(user: UserProfile) {
        _uiState.update {
            it.copy(
                selectedRecipient = user,
                recipientError = null,
                submitError = null,
                idempotencyKey = UUID.randomUUID().toString(),
            )
        }
    }

    fun updateAmount(value: String) {
        _uiState.update {
            it.copy(
                amountInput = value,
                amountError = null,
                submitError = null,
                idempotencyKey = UUID.randomUUID().toString(),
            )
        }
    }

    fun requestConfirmation() {
        val state = _uiState.value
        val recipient = state.selectedRecipient
        val amountMinor = MoneyFormatter.parseToMinorUnits(state.amountInput)
        val balanceMinor = state.wallet?.balanceMinor

        val recipientErr = if (recipient == null) "Select a recipient." else null
        val amountErr = when {
            amountMinor == null -> "Enter a valid positive amount (up to 2 decimals)."
            balanceMinor != null && amountMinor > balanceMinor ->
                "Insufficient balance (available: ${MoneyFormatter.format(balanceMinor)})."
            else -> null
        }

        if (recipientErr != null || amountErr != null) {
            _uiState.update { it.copy(recipientError = recipientErr, amountError = amountErr) }
            return
        }
        _uiState.update { it.copy(showConfirmDialog = true, submitError = null) }
    }

    fun dismissConfirmation() {
        _uiState.update { it.copy(showConfirmDialog = false) }
    }

    fun confirmTransfer() {
        val state = _uiState.value
        if (state.isSubmitting) return
        val recipient = state.selectedRecipient ?: return
        val amountMinor = MoneyFormatter.parseToMinorUnits(state.amountInput) ?: return
        // Reuse the SAME idempotencyKey for retries of the same payment draft.
        val key = state.idempotencyKey

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, showConfirmDialog = false, submitError = null) }
            walletRepository.transfer(
                receiverId = recipient.uid,
                amountMinor = amountMinor,
                idempotencyKey = key,
            ).fold(
                onSuccess = { txId ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            receipt = SendMoneyReceipt(
                                transactionId = txId,
                                recipient = recipient,
                                amountMinor = amountMinor,
                            ),
                            idempotencyKey = UUID.randomUUID().toString(),
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            submitError = e.localizedMessage ?: "Transfer failed. Please try again.",
                        )
                    }
                },
            )
        }
    }

    companion object {
        fun factory(
            receiverId: String?,
            authRepository: AuthRepository,
            userRepository: UserRepository,
            walletRepository: WalletRepository,
        ) = viewModelFactory {
            initializer {
                SendMoneyViewModel(
                    preselectedReceiverId = receiverId,
                    authRepository = authRepository,
                    userRepository = userRepository,
                    walletRepository = walletRepository,
                )
            }
        }
    }
}
