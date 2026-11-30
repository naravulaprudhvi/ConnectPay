package com.connectpay.app.feature.requests.domain.model

enum class RequestMode(val label: String) {
    EQUAL_SPLIT("Equal Split"),
    FLEXIBLE("Flexible Contribution"),
}

enum class RequestStatus { ACTIVE, COMPLETED, EXPIRED }

enum class ParticipantPaymentStatus { PENDING, PAID, EXPIRED }

data class ParticipantPayment(
    val uid: String,
    val username: String,
    val expectedAmountMinor: Long? = null,
    val paidAmountMinor: Long = 0L,
    val status: ParticipantPaymentStatus = ParticipantPaymentStatus.PENDING,
    val paidAtMillis: Long? = null,
    val transactionId: String? = null,
)

data class GroupPaymentRequest(
    val id: String,
    val conversationId: String,
    val groupTitle: String,
    val creatorId: String,
    val creatorName: String,
    val description: String,
    val mode: RequestMode,
    val totalAmountMinor: Long,
    val collectedAmountMinor: Long,
    val remainingAmountMinor: Long,
    val currencyCode: String = "INR",
    val status: RequestStatus,
    val qrPayload: String,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val participants: List<ParticipantPayment>,
)

data class ScannedPaymentRequestDetails(
    val requestId: String,
    val conversationId: String,
    val groupTitle: String,
    val creatorId: String,
    val creatorName: String,
    val description: String,
    val mode: RequestMode,
    val totalAmountMinor: Long,
    val collectedAmountMinor: Long,
    val remainingAmountMinor: Long,
    val currencyCode: String,
    val status: RequestStatus,
    val isExpired: Boolean,
    val expiresAtMillis: Long,
    val isCreator: Boolean,
    val isParticipant: Boolean,
    val alreadyPaid: Boolean,
    val canPay: Boolean,
    val expectedAmountMinor: Long?,
)
