package com.connectpay.app.feature.collections.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.MoneyFormatter
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.collections.domain.model.ScannedCollectionDetails
import com.connectpay.app.feature.requests.data.QrCodeHelper
import com.connectpay.app.feature.requests.data.ScannedQrTarget
import com.connectpay.app.feature.wallet.domain.WalletRepository
import com.connectpay.app.feature.wallet.domain.model.Wallet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ContributeCollectionUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val details: ScannedCollectionDetails? = null,
    val wallet: Wallet? = null,
    val amountInput: String = "",
    val noteInput: String = "",
    val anonymousToOthers: Boolean = false,
    val amountError: String? = null,
    val isSubmitting: Boolean = false,
    val showConfirmDialog: Boolean = false,
    val submitError: String? = null,
    val completedTransactionId: String? = null,
    val paidAmountMinor: Long? = null,
    val idempotencyKey: String = UUID.randomUUID().toString(),
)

class ContributeCollectionViewModel(
    private val collectionId: String,
    private val qrToken: String?,
    private val authRepository: AuthRepository,
    private val walletRepository: WalletRepository,
    private val collectionRepository: GroupCollectionRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ContributeCollectionUiState())
    val uiState: StateFlow<ContributeCollectionUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        val uid = authRepository.currentUserId
        if (uid != null) {
            viewModelScope.launch {
                walletRepository.observeWallet(uid).collect { w ->
                    _uiState.update { it.copy(wallet = w) }
                }
            }
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = null) }
            val queryPayload = if (!qrToken.isNullOrBlank()) {
                "connectpay://collect?id=$collectionId&t=$qrToken"
            } else {
                collectionId
            }
            collectionRepository.getCollectionDetails(queryPayload).fold(
                onSuccess = { details ->
                    val suggested = details.collection.suggestedAmountMinor
                    val defaultAmount = if (suggested != null && suggested > 0L) {
                        val major = suggested / 100
                        val paise = (suggested % 100).toString().padStart(2, '0')
                        "$major.$paise"
                    } else {
                        ""
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            details = details,
                            amountInput = defaultAmount,
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadError = e.localizedMessage ?: "Failed to load Group Collection details.",
                        )
                    }
                },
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

    fun updateNote(value: String) {
        _uiState.update { it.copy(noteInput = value.take(100), submitError = null) }
    }

    fun toggleAnonymous(value: Boolean) {
        _uiState.update { it.copy(anonymousToOthers = value) }
    }

    fun requestConfirmation() {
        val state = _uiState.value
        val details = state.details ?: return
        val col = details.collection

        if (!details.canContribute || col.effectiveStatus() != CollectionStatus.ACTIVE) {
            _uiState.update {
                it.copy(submitError = details.blockReason ?: "This collection is not accepting contributions.")
            }
            return
        }

        val amountMinor = MoneyFormatter.parseToMinorUnits(state.amountInput)
        val balanceMinor = state.wallet?.balanceMinor
        val err = when {
            amountMinor == null || amountMinor <= 0L -> "Enter a valid positive amount in ₹."
            amountMinor > col.remainingAmountMinor ->
                "Amount exceeds remaining target (${MoneyFormatter.format(col.remainingAmountMinor)})."
            balanceMinor != null && amountMinor > balanceMinor ->
                "Insufficient Demo Wallet balance (available: ${MoneyFormatter.format(balanceMinor)})."
            else -> null
        }
        if (err != null) {
            _uiState.update { it.copy(amountError = err) }
            return
        }
        _uiState.update { it.copy(showConfirmDialog = true, submitError = null) }
    }

    fun dismissConfirmation() {
        _uiState.update { it.copy(showConfirmDialog = false) }
    }

    fun confirmContribution() {
        val state = _uiState.value
        if (state.isSubmitting) return
        val details = state.details ?: return
        val amountMinor = MoneyFormatter.parseToMinorUnits(state.amountInput) ?: return
        val key = state.idempotencyKey
        val effectiveQrToken = qrToken?.takeIf { it.isNotBlank() }
            ?: (QrCodeHelper.parseQrTarget(details.collection.qrPayload) as? ScannedQrTarget.Collection)?.qrToken

        viewModelScope.launch {
            _uiState.update { it.copy(isSubmitting = true, showConfirmDialog = false, submitError = null) }
            collectionRepository.contribute(
                collectionId = details.collection.id,
                qrToken = effectiveQrToken,
                amountMinor = amountMinor,
                idempotencyKey = key,
                note = state.noteInput.trim().ifBlank { null },
                anonymousToOthers = state.anonymousToOthers,
            ).fold(
                onSuccess = { res ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            completedTransactionId = res.transactionId,
                            paidAmountMinor = amountMinor,
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(
                            isSubmitting = false,
                            submitError = e.localizedMessage ?: "Contribution failed. Please try again.",
                        )
                    }
                },
            )
        }
    }

    companion object {
        fun factory(
            collectionId: String,
            qrToken: String?,
            authRepository: AuthRepository,
            walletRepository: WalletRepository,
            collectionRepository: GroupCollectionRepository,
        ) = viewModelFactory {
            initializer {
                ContributeCollectionViewModel(
                    collectionId = collectionId,
                    qrToken = qrToken,
                    authRepository = authRepository,
                    walletRepository = walletRepository,
                    collectionRepository = collectionRepository,
                )
            }
        }
    }
}
