package com.connectpay.app.feature.requests.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.connectpay.app.core.common.UiState
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.requests.domain.PaymentRequestRepository
import com.connectpay.app.feature.requests.domain.model.GroupPaymentRequest
import com.connectpay.app.feature.requests.domain.model.ParticipantPaymentStatus
import com.connectpay.app.feature.requests.domain.model.RequestStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

data class GroupRequestDetailUiData(
    val request: GroupPaymentRequest,
    val currentUserId: String,
    val remainingMillis: Long,
    val isExpiredByClock: Boolean,
    val canCurrentUserPay: Boolean,
    val expectedShareMinor: Long?,
)

class GroupRequestDetailViewModel(
    private val requestId: String,
    private val authRepository: AuthRepository,
    private val paymentRequestRepository: PaymentRequestRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<UiState<GroupRequestDetailUiData>>(UiState.Loading)
    val uiState: StateFlow<UiState<GroupRequestDetailUiData>> = _uiState.asStateFlow()

    private val tickerFlow = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1_000L)
        }
    }

    init {
        loadRequest()
    }

    fun retry() = loadRequest()

    private fun loadRequest() {
        val uid = authRepository.currentUserId.orEmpty()
        _uiState.value = UiState.Loading
        viewModelScope.launch {
            combine(
                paymentRequestRepository.observeRequest(requestId),
                tickerFlow,
            ) { req, now ->
                req?.let {
                    val remaining = (it.expiresAtMillis - now).coerceAtLeast(0L)
                    val expired = it.status == RequestStatus.EXPIRED ||
                        (it.status == RequestStatus.ACTIVE && remaining == 0L)
                    val myPart = it.participants.firstOrNull { p -> p.uid == uid }
                    val canPay = it.creatorId != uid &&
                        myPart != null &&
                        myPart.status == ParticipantPaymentStatus.PENDING &&
                        it.status == RequestStatus.ACTIVE &&
                        !expired
                    GroupRequestDetailUiData(
                        request = it,
                        currentUserId = uid,
                        remainingMillis = remaining,
                        isExpiredByClock = expired,
                        canCurrentUserPay = canPay,
                        expectedShareMinor = myPart?.expectedAmountMinor,
                    )
                }
            }
                .catch { e ->
                    _uiState.value = UiState.Error(e.localizedMessage ?: "Failed to load payment request.")
                }
                .collect { data ->
                    if (data == null) {
                        _uiState.value = UiState.Error("Payment request not found.")
                    } else {
                        _uiState.value = UiState.Success(data)
                    }
                }
        }
    }

    companion object {
        fun factory(
            requestId: String,
            authRepository: AuthRepository,
            paymentRequestRepository: PaymentRequestRepository,
        ) = viewModelFactory {
            initializer {
                GroupRequestDetailViewModel(requestId, authRepository, paymentRequestRepository)
            }
        }
    }
}
