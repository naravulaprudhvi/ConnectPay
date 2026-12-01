package com.connectpay.app.feature.pro.domain

import com.connectpay.app.feature.pro.domain.model.ProPaymentSession
import com.connectpay.app.feature.pro.domain.model.ProSubscriptionState
import kotlinx.coroutines.flow.Flow

interface ProRepository {
    fun observeProStatus(): Flow<ProSubscriptionState>
    suspend fun refreshProStatus(): Result<ProSubscriptionState>
    suspend fun createProPayment(): Result<ProPaymentSession>
    suspend fun getPaymentDetails(paymentId: String): Result<ProPaymentSession>
}
