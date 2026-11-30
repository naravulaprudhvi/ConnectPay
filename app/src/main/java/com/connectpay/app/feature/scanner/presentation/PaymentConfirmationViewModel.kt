package com.connectpay.app.feature.scanner.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.requests.domain.model.RequestMode
import com.connectpay.app.feature.requests.domain.model.ScannedPaymentRequestDetails
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class PaymentConfirmationUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val details: ScannedPaymentRequestDetails? = null,
    val wallet: Wallet? = null,
    val amountInput: String = "",
    val amountError: String? = null,
    val remainingMillis: Long = 0L,
    val isSubmitting: Boolean = false,
    val submitError: String? = null,
    val completedTransactionId: String? = null,
    val paidAmountMinor: Long? = null,
    val idempotencyKey: String = UUID.randomUUID().toString(),
)

class PaymentConfirmationViewModel(
    private val requestId: String,
    private val preselectedAmountMinor: Long?,
    private val authRepository: AuthRepository,
    private val walletRepository: WalletRepository,
    private val paymentRequestRepository: PaymentRequestRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PaymentConfirmationUiState())
    val uiState: StateFlow<PaymentConfirmationUiState> = _uiState.asStateFlow()

    init {
        loadDetails()
        startCountdown()
    }

    private fun startCountdown() {
        viewModelScope.launch {
            while (true) {
                val expires = _uiState.value.details?.expiresAtMillis
                if (expires != null) {
                    val rem = (expires - System.currentTimeMillis()).coerceAtLeast(0L)
                    _uiState.update { it.copy(remainingMillis = rem) }
                }
                delay(1_000L)
            }
        }
    }

    fun loadDetails() {
        val uid = authRepository.currentUserId
        if (uid != null) {
            viewModelScope.launch {
                walletRepository.observeWallet(uid).collect { wallet ->
                    _uiState.update { it.copy(wallet = wallet) }
                }
            }
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            paymentRequestRepository.getPaymentRequestDetails(requestId).fold(
                onSuccess = { details ->
                    val defaultAmount = preselectedAmountMinor ?: details.expectedAmountMinor
                    val defaultInput = if (defaultAmount != null && defaultAmount > 0L) {
                        val major = defaultAmount / 100
                        val paise = (defaultAmount % 100).toString().padStart(2, '0')
                        "$major.$paise"
                    } else {
                        ""
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            details = details,
                            amountInput = defaultInput,
                            remainingMillis = (details.expiresAtMillis - System.currentTimeMillis()).coerceAtLeast(0L),
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadError = e.localizedMessage ?: "Failed to load payment request.",
                        )
                    }
                },
            )
        }
    }

    fun updateAmountInput(value: String) {
        _uiState.update {
            it.copy(
                amountInput = value,
                amountError = null,
                submitError = null,
                idempotencyKey = UUID.randomUUID().toString(),
            )
        }
    }

    fun confirmAndPay() {
        val state = _uiState.value
        if (state.isSubmitting) return
        val details = state.details ?: return

        if (details.isExpired || state.remainingMillis == 0L) {
            _uiState.update { it.copy(submitError = "This payment request has expired.") }
            return
        }

        val amountMinor = if (details.mode == RequestMode.EQUAL_SPLIT) {
            details.expectedAmountMinor
        } else {
            MoneyFormatter.parseToMinorUnits(state.amountInput)
        }

        val balanceMinor = state.wallet?.balanceMinor
        val err = when {
            amountMinor == null || amountMinor <= 0L -> "Enter a valid positive amount in ₹."
            details.mode == RequestMode.FLEXIBLE && amountMinor > details.remainingAmountMinor ->
                "Amount exceeds remaining target (${MoneyFormatter.format(details.remainingAmountMinor)})."
            balanceMinor != null && amountMinor > balanceMinor ->
                "Insufficient balance (available: ${MoneyFormatter.format(balanceMinor)})."
            else -> null
        }
        if (err != null) {
            _uiState.update { it.copy(amountError = err) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, submitError = null) }
            paymentRequestRepository.payGroupPaymentRequest(
                requestId = details.requestId,
                amountMinor = amountMinor!!,
                idempotencyKey = state.idempotencyKey,
            ).fold(
                onSuccess = { txId ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            completedTransactionId = txId,
                            paidAmountMinor = amountMinor,
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            submitError = e.localizedMessage ?: "Payment failed.",
                        )
                    }
                },
            )
        }
    }

    companion object {
        fun factory(
            requestId: String,
            preselectedAmountMinor: Long?,
            authRepository: AuthRepository,
            walletRepository: WalletRepository,
            paymentRequestRepository: PaymentRequestRepository,
        ) = viewModelFactory {
            initializer {
                PaymentConfirmationViewModel(
                    requestId = requestId,
                    preselectedAmountMinor = preselectedAmountMinor,
                    authRepository = authRepository,
                    walletRepository = walletRepository,
                    paymentRequestRepository = paymentRequestRepository,
                )
            }
        }
    }
}
