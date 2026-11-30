package com.connectpay.app.feature.requests.domain

import com.connectpay.app.feature.requests.domain.model.GroupPaymentRequest
import com.connectpay.app.feature.requests.domain.model.RequestMode
import com.connectpay.app.feature.requests.domain.model.ScannedPaymentRequestDetails
import kotlinx.coroutines.flow.Flow

interface PaymentRequestRepository {
    fun observeRequest(requestId: String): Flow<GroupPaymentRequest?>
    fun observeRequestsForConversation(conversationId: String): Flow<List<GroupPaymentRequest>>

    suspend fun createGroupPaymentRequest(
        conversationId: String,
        description: String,
        mode: RequestMode,
        totalAmountMinor: Long,
        participantIds: List<String>,
    ): Result<String>

    suspend fun getPaymentRequestDetails(qrPayloadOrId: String): Result<ScannedPaymentRequestDetails>

    suspend fun payGroupPaymentRequest(
        requestId: String,
        amountMinor: Long,
        idempotencyKey: String,
    ): Result<String>
}
