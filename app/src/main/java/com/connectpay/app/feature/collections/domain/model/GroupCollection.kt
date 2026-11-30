package com.connectpay.app.feature.collections.domain.model

enum class CollectionStatus(val label: String) {
    ACTIVE("Active"),
    COMPLETED("Completed"),
    EXPIRED("Expired"),
    CANCELLED("Cancelled"),
}

enum class CollectionVisibility(val label: String, val subtitle: String) {
    OPEN_LINK("Open Link & QR", "Any signed-in ConnectPay user with the QR or link can contribute"),
    INVITED_ONLY("Invited Only", "Only you and selected group members can view & contribute"),
}

enum class ContributorPrivacy(val label: String) {
    CREATOR_ONLY("Organizer only (private from others)"),
    PUBLIC_FIRST_NAME("First-name attribution"),
}

data class GroupCollection(
    val id: String,
    val title: String,
    val description: String,
    val category: String = "General",
    val creatorId: String,
    val creatorName: String,
    val conversationId: String? = null,
    val invitedMemberIds: List<String> = emptyList(),
    val visibility: CollectionVisibility = CollectionVisibility.OPEN_LINK,
    val contributorPrivacy: ContributorPrivacy = ContributorPrivacy.CREATOR_ONLY,
    val allowMultipleContributions: Boolean = false,
    val targetAmountMinor: Long,
    val suggestedAmountMinor: Long? = null,
    val collectedAmountMinor: Long = 0L,
    val remainingAmountMinor: Long = targetAmountMinor,
    val contributorCount: Int = 0,
    val contributionCount: Int = 0,
    val currencyCode: String = "INR",
    val status: CollectionStatus = CollectionStatus.ACTIVE,
    val qrPayload: String,
    val shareUrl: String,
    val isDemoCollection: Boolean = true,
    val createdAtMillis: Long = 0L,
    val expiresAtMillis: Long = 0L,
    val cancelledAtMillis: Long? = null,
    val completedAtMillis: Long? = null,
) {
    fun effectiveStatus(nowMillis: Long = System.currentTimeMillis()): CollectionStatus = when {
        status == CollectionStatus.CANCELLED -> CollectionStatus.CANCELLED
        status == CollectionStatus.COMPLETED || remainingAmountMinor <= 0L -> CollectionStatus.COMPLETED
        status == CollectionStatus.EXPIRED || (expiresAtMillis > 0L && nowMillis > expiresAtMillis) -> CollectionStatus.EXPIRED
        else -> CollectionStatus.ACTIVE
    }
}

data class CollectionContribution(
    val id: String,
    val collectionId: String,
    val collectionTitle: String,
    val contributorId: String,
    val contributorName: String,
    val anonymousToOthers: Boolean = false,
    val amountMinor: Long,
    val currencyCode: String = "INR",
    val transactionId: String,
    val note: String? = null,
    val isTestTransaction: Boolean = true,
    val createdAtMillis: Long = 0L,
)

data class ScannedCollectionDetails(
    val collection: GroupCollection,
    val canContribute: Boolean,
    val alreadyContributed: Boolean,
    val blockReason: String? = null,
)

data class CreatedCollectionResult(
    val collectionId: String,
    val qrPayload: String,
    val shareUrl: String,
    val expiresAtMillis: Long,
)

data class ContributeResult(
    val transactionId: String,
    val contributionId: String,
    val duplicate: Boolean,
)
