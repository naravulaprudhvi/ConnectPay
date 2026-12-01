package com.connectpay.app.feature.pro.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.pro.domain.ProRepository
import com.connectpay.app.feature.pro.domain.model.ProPaymentSession
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ProUiData(
    val subscription: ProSubscriptionState = ProSubscriptionState(),
    val activePaymentSession: ProPaymentSession? = null,
    val isCreatingQr: Boolean = false,
    val isCheckingPayment: Boolean = false,
    val paymentSucceededSession: ProPaymentSession? = null,
    val errorMessage: String? = null,
    val isPreviewMode: Boolean = false,
)

class ProViewModel(
    private val authRepository: AuthRepository,
    private val proRepository: ProRepository,
) : ViewModel() {

    private val activePayment = MutableStateFlow<ProPaymentSession?>(null)
    private val isCreatingQr = MutableStateFlow(false)
    private val isCheckingPayment = MutableStateFlow(false)
    private val paymentSucceeded = MutableStateFlow<ProPaymentSession?>(null)
    private val errorMessage = MutableStateFlow<String?>(null)

    private val _uiState = MutableStateFlow<UiState<ProUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<ProUiData>> = _uiState.asStateFlow()

    private var observeJob: Job? = null
    private var pollJob: Job? = null

    init {
        load()
    }

    fun retry() = load()

    fun refreshStatus() {
        viewModelScope.launch {
            proRepository.refreshProStatus()
            activePayment.value?.let { current ->
                if (!current.isCompleted && !current.isQrExpired()) {
                    checkPaymentNow(current.paymentId)
                }
            }
        }
    }

    fun generatePaymentQr() {
        if (isCreatingQr.value) return
        viewModelScope.launch {
            isCreatingQr.value = true
            errorMessage.value = null
            paymentSucceeded.value = null
            proRepository.createProPayment().fold(
                onSuccess = { session ->
                    isCreatingQr.value = false
                    activePayment.value = session
                    startPollingPayment(session.paymentId)
                },
                onFailure = { err ->
                    isCreatingQr.value = false
                    errorMessage.value = err.localizedMessage
                        ?: "Could not generate ConnectPay Pro QR. Check backend connection."
                },
            )
        }
    }

    fun checkPaymentStatus() {
        val current = activePayment.value ?: return
        viewModelScope.launch {
            checkPaymentNow(current.paymentId)
        }
    }

    fun dismissPaymentCard() {
        pollJob?.cancel()
        activePayment.value = null
        paymentSucceeded.value = null
        errorMessage.value = null
    }

    private fun startPollingPayment(paymentId: String) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (isActive) {
                delay(2_500L)
                val finished = checkPaymentNow(paymentId)
                if (finished) break
            }
        }
    }

    private suspend fun checkPaymentNow(paymentId: String): Boolean {
        isCheckingPayment.value = true
        val res = proRepository.getPaymentDetails(paymentId)
        isCheckingPayment.value = false

        val session = res.getOrNull() ?: return false
        activePayment.value = session
        return when {
            session.isCompleted -> {
                pollJob?.cancel()
                paymentSucceeded.value = session
                proRepository.refreshProStatus()
                true
            }
            session.isQrExpired() -> {
                pollJob?.cancel()
                true
            }
            session.isFailed -> {
                pollJob?.cancel()
                errorMessage.value = "Demo payment failed. Please generate a new QR and retry."
                true
            }
            else -> false
        }
    }

    private fun load() {
        observeJob?.cancel()
        if (!authRepository.isFirebaseConfigured) {
            _uiState.value = UiState.Success(ProUiData(isPreviewMode = true))
            return
        }

        _uiState.value = UiState.Loading
        viewModelScope.launch {
            proRepository.refreshProStatus()
        }

        observeJob = viewModelScope.launch {
            combine(
                proRepository.observeProStatus(),
                activePayment,
                isCreatingQr,
                isCheckingPayment,
                combine(paymentSucceeded, errorMessage) { ok, err -> ok to err },
            ) { sub, payment, creating, checking, (ok, err) ->
                ProUiData(
                    subscription = sub,
                    activePaymentSession = payment,
                    isCreatingQr = creating,
                    isCheckingPayment = checking,
                    paymentSucceededSession = ok,
                    errorMessage = err,
                )
            }
                .catch { err ->
                    _uiState.value = UiState.Error(err.localizedMessage ?: "Failed to load ConnectPay Pro.")
                }
                .collect { data ->
                    _uiState.value = UiState.Success(data)
                }
        }
    }

    override fun onCleared() {
        pollJob?.cancel()
        super.onCleared()
    }

    companion object {
        fun factory(
            authRepository: AuthRepository,
            proRepository: ProRepository,
        ) = viewModelFactory {
            initializer { ProViewModel(authRepository, proRepository) }
        }
    }
}
