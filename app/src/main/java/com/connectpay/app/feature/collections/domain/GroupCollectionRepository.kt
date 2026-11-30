package com.connectpay.app.feature.collections.domain

import com.connectpay.app.feature.collections.domain.model.CollectionContribution
import com.connectpay.app.feature.collections.domain.model.CollectionVisibility
import com.connectpay.app.feature.collections.domain.model.ContributeResult
import com.connectpay.app.feature.collections.domain.model.ContributorPrivacy
import com.connectpay.app.feature.collections.domain.model.CreatedCollectionResult
import com.connectpay.app.feature.collections.domain.model.GroupCollection
import com.connectpay.app.feature.collections.domain.model.ScannedCollectionDetails
import kotlinx.coroutines.flow.Flow

interface GroupCollectionRepository {
    fun observeMyCollections(userId: String): Flow<List<GroupCollection>>
    fun observeCollection(collectionId: String): Flow<GroupCollection?>
    fun observeContributions(
        collectionId: String,
        currentUserId: String,
        isCreator: Boolean,
    ): Flow<List<CollectionContribution>>

    suspend fun createCollection(
        title: String,
        description: String,
        category: String,
        targetAmountMinor: Long,
        suggestedAmountMinor: Long?,
        expiresAtMillis: Long,
        visibility: CollectionVisibility,
        contributorPrivacy: ContributorPrivacy,
        allowMultipleContributions: Boolean,
        conversationId: String? = null,
        invitedMemberIds: List<String> = emptyList(),
    ): Result<CreatedCollectionResult>

    suspend fun getCollectionDetails(qrPayloadOrId: String): Result<ScannedCollectionDetails>

    suspend fun contribute(
        collectionId: String,
        qrToken: String?,
        amountMinor: Long,
        idempotencyKey: String,
        note: String? = null,
        anonymousToOthers: Boolean = false,
    ): Result<ContributeResult>

    suspend fun cancelCollection(collectionId: String): Result<Unit>
}
