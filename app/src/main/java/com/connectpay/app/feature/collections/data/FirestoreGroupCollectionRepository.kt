package com.connectpay.app.feature.collections.data

import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.FunctionNames
import com.connectpay.app.core.network.ConnectPayApiClient
import com.connectpay.app.feature.collections.domain.GroupCollectionRepository
import com.connectpay.app.feature.collections.domain.model.CollectionContribution
import com.connectpay.app.feature.collections.domain.model.CollectionStatus
import com.connectpay.app.feature.collections.domain.model.CollectionVisibility
import com.connectpay.app.feature.collections.domain.model.ContributeResult
import com.connectpay.app.feature.collections.domain.model.ContributorPrivacy
import com.connectpay.app.feature.collections.domain.model.CreatedCollectionResult
import com.connectpay.app.feature.collections.domain.model.GroupCollection
import com.connectpay.app.feature.collections.domain.model.ScannedCollectionDetails
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class FirestoreGroupCollectionRepository(
    private val firebase: FirebaseProvider,
    private val apiClient: ConnectPayApiClient? = null,
) : GroupCollectionRepository {

    override fun observeMyCollections(userId: String): Flow<List<GroupCollection>> {
        if (!firebase.isConfigured || userId.isBlank()) return flowOf(emptyList())

        val createdFlow = callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.GROUP_COLLECTIONS)
                .whereEqualTo("creatorId", userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.documents.orEmpty().mapNotNull { it.toGroupCollection() })
                }
            awaitClose { reg.remove() }
        }

        val invitedFlow = callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.GROUP_COLLECTIONS)
                .whereArrayContains("invitedMemberIds", userId)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.documents.orEmpty().mapNotNull { it.toGroupCollection() })
                }
            awaitClose { reg.remove() }
        }

        return combine(createdFlow, invitedFlow) { created, invited ->
            (created + invited)
                .distinctBy { it.id }
                .sortedByDescending { it.createdAtMillis }
        }
    }

    override fun observeCollection(collectionId: String): Flow<GroupCollection?> {
        if (!firebase.isConfigured || collectionId.isBlank()) return flowOf(null)
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.GROUP_COLLECTIONS)
                .document(collectionId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.toGroupCollection())
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeContributions(
        collectionId: String,
        currentUserId: String,
        isCreator: Boolean,
    ): Flow<List<CollectionContribution>> {
        if (!firebase.isConfigured || collectionId.isBlank() || currentUserId.isBlank()) {
            return flowOf(emptyList())
        }
        return callbackFlow {
            val baseCol = firebase.firestore
                .collection(FirestorePaths.GROUP_COLLECTIONS)
                .document(collectionId)
                .collection(FirestorePaths.CONTRIBUTIONS)

            // Match Firestore privacy rule strictly: organizer sees all, contributors only query their own.
            val query: Query = if (isCreator) {
                baseCol.orderBy("createdAt", Query.Direction.DESCENDING)
            } else {
                baseCol
                    .whereEqualTo("contributorId", currentUserId)
                    .orderBy("createdAt", Query.Direction.DESCENDING)
            }

            val reg = query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                val items = snapshot?.documents.orEmpty().mapNotNull { doc ->
                    val amount = doc.getLong("amountMinor") ?: return@mapNotNull null
                    val anon = doc.getBoolean("anonymousToOthers") == true
                    val rawName = doc.getString("contributorName") ?: "Contributor"
                    CollectionContribution(
                        id = doc.id,
                        collectionId = doc.getString("collectionId") ?: collectionId,
                        collectionTitle = doc.getString("collectionTitle") ?: "Group Collection",
                        contributorId = doc.getString("contributorId") ?: "",
                        contributorName = if (anon && !isCreator) "Anonymous" else rawName,
                        anonymousToOthers = anon,
                        amountMinor = amount,
                        currencyCode = doc.getString("currencyCode") ?: "INR",
                        transactionId = doc.getString("transactionId") ?: "",
                        note = doc.getString("note"),
                        isTestTransaction = doc.getBoolean("isTestTransaction") ?: true,
                        createdAtMillis = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L,
                    )
                }
                trySend(items)
            }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun createCollection(
        title: String,
        description: String,
        category: String,
        targetAmountMinor: Long,
        suggestedAmountMinor: Long?,
        expiresAtMillis: Long,
        visibility: CollectionVisibility,
        contributorPrivacy: ContributorPrivacy,
        allowMultipleContributions: Boolean,
        conversationId: String?,
        invitedMemberIds: List<String>,
    ): Result<CreatedCollectionResult> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        if (apiClient?.isConfigured == true) {
            val res = apiClient.postJson(
                "/api/collections/create",
                JSONObject().apply {
                    put("title", title.trim())
                    put("description", description.trim())
                    put("category", category)
                    put("targetAmountMinor", targetAmountMinor)
                    if (suggestedAmountMinor != null) put("suggestedAmountMinor", suggestedAmountMinor)
                    put("expiresAtMillis", expiresAtMillis)
                    put("visibility", visibility.name)
                    put("contributorPrivacy", contributorPrivacy.name)
                    put("allowMultipleContributions", allowMultipleContributions)
                    if (!conversationId.isNullOrBlank()) put("conversationId", conversationId)
                    put("invitedMemberIds", JSONArray(invitedMemberIds))
                },
            )
            return@suspendRunCatching CreatedCollectionResult(
                collectionId = res.getString("collectionId"),
                qrPayload = res.getString("qrPayload"),
                shareUrl = res.getString("shareUrl"),
                expiresAtMillis = res.getLong("expiresAtMillis"),
            )
        }

        val payload = hashMapOf<String, Any?>(
            "title" to title.trim(),
            "description" to description.trim(),
            "category" to category,
            "targetAmountMinor" to targetAmountMinor,
            "suggestedAmountMinor" to suggestedAmountMinor,
            "expiresAtMillis" to expiresAtMillis,
            "visibility" to visibility.name,
            "contributorPrivacy" to contributorPrivacy.name,
            "allowMultipleContributions" to allowMultipleContributions,
            "conversationId" to conversationId,
            "invitedMemberIds" to invitedMemberIds,
        )
        val result = firebase.functions
            .getHttpsCallable(FunctionNames.CREATE_GROUP_COLLECTION)
            .call(payload)
            .await()
        @Suppress("UNCHECKED_CAST")
        val data = checkNotNull(result.data as? Map<String, Any?>) { "Invalid server response." }
        CreatedCollectionResult(
            collectionId = data["collectionId"] as String,
            qrPayload = data["qrPayload"] as String,
            shareUrl = data["shareUrl"] as String,
            expiresAtMillis = (data["expiresAtMillis"] as Number).toLong(),
        )
    }

    override suspend fun getCollectionDetails(qrPayloadOrId: String): Result<ScannedCollectionDetails> =
        suspendRunCatching {
            check(firebase.isConfigured) { "Firebase is not configured." }
            if (apiClient?.isConfigured == true) {
                val res = apiClient.postJson(
                    "/api/collections/details",
                    JSONObject().apply { put("qrPayload", qrPayloadOrId) },
                )
                return@suspendRunCatching parseDetailsJson(res)
            }

            val result = firebase.functions
                .getHttpsCallable(FunctionNames.GET_GROUP_COLLECTION_DETAILS)
                .call(hashMapOf("qrPayload" to qrPayloadOrId))
                .await()
            @Suppress("UNCHECKED_CAST")
            val data = checkNotNull(result.data as? Map<String, Any?>) { "Invalid server response." }
            parseDetailsMap(data)
        }

    override suspend fun contribute(
        collectionId: String,
        qrToken: String?,
        amountMinor: Long,
        idempotencyKey: String,
        note: String?,
        anonymousToOthers: Boolean,
    ): Result<ContributeResult> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        if (apiClient?.isConfigured == true) {
            val res = apiClient.postJson(
                "/api/collections/contribute",
                JSONObject().apply {
                    put("collectionId", collectionId)
                    if (!qrToken.isNullOrBlank()) put("qrToken", qrToken)
                    put("amountMinor", amountMinor)
                    put("idempotencyKey", idempotencyKey)
                    if (!note.isNullOrBlank()) put("note", note.trim())
                    put("anonymousToOthers", anonymousToOthers)
                },
            )
            return@suspendRunCatching ContributeResult(
                transactionId = res.getString("transactionId"),
                contributionId = res.optString("contributionId"),
                duplicate = res.optBoolean("duplicate", false),
            )
        }

        val payload = hashMapOf<String, Any?>(
            "collectionId" to collectionId,
            "qrToken" to qrToken,
            "amountMinor" to amountMinor,
            "idempotencyKey" to idempotencyKey,
            "note" to note?.trim(),
            "anonymousToOthers" to anonymousToOthers,
        )
        val result = firebase.functions
            .getHttpsCallable(FunctionNames.CONTRIBUTE_TO_GROUP_COLLECTION)
            .call(payload)
            .await()
        @Suppress("UNCHECKED_CAST")
        val data = checkNotNull(result.data as? Map<String, Any?>) { "Invalid server response." }
        ContributeResult(
            transactionId = data["transactionId"] as String,
            contributionId = data["contributionId"] as? String ?: "",
            duplicate = data["duplicate"] as? Boolean ?: false,
        )
    }

    override suspend fun cancelCollection(collectionId: String): Result<Unit> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        if (apiClient?.isConfigured == true) {
            apiClient.postJson(
                "/api/collections/cancel",
                JSONObject().apply { put("collectionId", collectionId) },
            )
            return@suspendRunCatching Unit
        }

        firebase.functions
            .getHttpsCallable(FunctionNames.CANCEL_GROUP_COLLECTION)
            .call(hashMapOf("collectionId" to collectionId))
            .await()
        Unit
    }

    private fun parseDetailsJson(json: JSONObject): ScannedCollectionDetails {
        val statusStr = json.optString("status", "ACTIVE").uppercase(Locale.US)
        val visStr = json.optString("visibility", "OPEN_LINK").uppercase(Locale.US)
        val privStr = json.optString("contributorPrivacy", "CREATOR_ONLY").uppercase(Locale.US)
        val collection = GroupCollection(
            id = json.getString("collectionId"),
            title = json.optString("title"),
            description = json.optString("description"),
            category = json.optString("category", "General"),
            creatorId = json.getString("creatorId"),
            creatorName = json.optString("creatorName", "Organizer"),
            visibility = runCatching { CollectionVisibility.valueOf(visStr) }.getOrDefault(CollectionVisibility.OPEN_LINK),
            contributorPrivacy = runCatching { ContributorPrivacy.valueOf(privStr) }.getOrDefault(ContributorPrivacy.CREATOR_ONLY),
            allowMultipleContributions = json.optBoolean("allowMultipleContributions", false),
            targetAmountMinor = json.getLong("targetAmountMinor"),
            suggestedAmountMinor = if (json.isNull("suggestedAmountMinor")) null else json.optLong("suggestedAmountMinor"),
            collectedAmountMinor = json.optLong("collectedAmountMinor", 0L),
            remainingAmountMinor = json.optLong("remainingAmountMinor", 0L),
            contributorCount = json.optInt("contributorCount", 0),
            contributionCount = json.optInt("contributionCount", 0),
            currencyCode = json.optString("currencyCode", "INR"),
            status = runCatching { CollectionStatus.valueOf(statusStr) }.getOrDefault(CollectionStatus.ACTIVE),
            qrPayload = json.optString("qrPayload"),
            shareUrl = json.optString("shareUrl"),
            createdAtMillis = json.optLong("createdAtMillis", 0L),
            expiresAtMillis = json.optLong("expiresAtMillis", 0L),
        )
        return ScannedCollectionDetails(
            collection = collection,
            canContribute = json.optBoolean("canContribute", false),
            alreadyContributed = json.optBoolean("alreadyContributed", false),
            blockReason = if (json.isNull("blockReason")) null else json.optString("blockReason").takeIf { it.isNotBlank() },
        )
    }

    private fun parseDetailsMap(data: Map<String, Any?>): ScannedCollectionDetails {
        val statusStr = (data["status"] as? String ?: "ACTIVE").uppercase(Locale.US)
        val visStr = (data["visibility"] as? String ?: "OPEN_LINK").uppercase(Locale.US)
        val privStr = (data["contributorPrivacy"] as? String ?: "CREATOR_ONLY").uppercase(Locale.US)
        val collection = GroupCollection(
            id = data["collectionId"] as String,
            title = data["title"] as? String ?: "",
            description = data["description"] as? String ?: "",
            category = data["category"] as? String ?: "General",
            creatorId = data["creatorId"] as String,
            creatorName = data["creatorName"] as? String ?: "Organizer",
            visibility = runCatching { CollectionVisibility.valueOf(visStr) }.getOrDefault(CollectionVisibility.OPEN_LINK),
            contributorPrivacy = runCatching { ContributorPrivacy.valueOf(privStr) }.getOrDefault(ContributorPrivacy.CREATOR_ONLY),
            allowMultipleContributions = data["allowMultipleContributions"] as? Boolean ?: false,
            targetAmountMinor = (data["targetAmountMinor"] as Number).toLong(),
            suggestedAmountMinor = (data["suggestedAmountMinor"] as? Number)?.toLong(),
            collectedAmountMinor = (data["collectedAmountMinor"] as? Number)?.toLong() ?: 0L,
            remainingAmountMinor = (data["remainingAmountMinor"] as? Number)?.toLong() ?: 0L,
            contributorCount = (data["contributorCount"] as? Number)?.toInt() ?: 0,
            contributionCount = (data["contributionCount"] as? Number)?.toInt() ?: 0,
            currencyCode = data["currencyCode"] as? String ?: "INR",
            status = runCatching { CollectionStatus.valueOf(statusStr) }.getOrDefault(CollectionStatus.ACTIVE),
            qrPayload = data["qrPayload"] as? String ?: "",
            shareUrl = data["shareUrl"] as? String ?: "",
            createdAtMillis = (data["createdAtMillis"] as? Number)?.toLong() ?: 0L,
            expiresAtMillis = (data["expiresAtMillis"] as? Number)?.toLong() ?: 0L,
        )
        return ScannedCollectionDetails(
            collection = collection,
            canContribute = data["canContribute"] as? Boolean ?: false,
            alreadyContributed = data["alreadyContributed"] as? Boolean ?: false,
            blockReason = data["blockReason"] as? String,
        )
    }

    private fun DocumentSnapshot.toGroupCollection(): GroupCollection? {
        if (!exists()) return null
        val creatorId = getString("creatorId") ?: return null
        val title = getString("title") ?: return null
        val status = runCatching {
            CollectionStatus.valueOf((getString("status") ?: "ACTIVE").uppercase(Locale.US))
        }.getOrDefault(CollectionStatus.ACTIVE)
        val visibility = runCatching {
            CollectionVisibility.valueOf((getString("visibility") ?: "OPEN_LINK").uppercase(Locale.US))
        }.getOrDefault(CollectionVisibility.OPEN_LINK)
        val privacy = runCatching {
            ContributorPrivacy.valueOf((getString("contributorPrivacy") ?: "CREATOR_ONLY").uppercase(Locale.US))
        }.getOrDefault(ContributorPrivacy.CREATOR_ONLY)
        @Suppress("UNCHECKED_CAST")
        val invited = (get("invitedMemberIds") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
        return GroupCollection(
            id = id,
            title = title,
            description = getString("description") ?: "",
            category = getString("category") ?: "General",
            creatorId = creatorId,
            creatorName = getString("creatorName") ?: "Organizer",
            conversationId = getString("conversationId"),
            invitedMemberIds = invited,
            visibility = visibility,
            contributorPrivacy = privacy,
            allowMultipleContributions = getBoolean("allowMultipleContributions") ?: false,
            targetAmountMinor = getLong("targetAmountMinor") ?: 0L,
            suggestedAmountMinor = getLong("suggestedAmountMinor"),
            collectedAmountMinor = getLong("collectedAmountMinor") ?: 0L,
            remainingAmountMinor = getLong("remainingAmountMinor") ?: 0L,
            contributorCount = (getLong("contributorCount") ?: 0L).toInt(),
            contributionCount = (getLong("contributionCount") ?: 0L).toInt(),
            currencyCode = getString("currencyCode") ?: "INR",
            status = status,
            qrPayload = getString("qrPayload") ?: "connectpay://collect?id=$id",
            shareUrl = getString("shareUrl") ?: "https://connectpay.app/collect/$id",
            isDemoCollection = getBoolean("isDemoCollection") ?: true,
            createdAtMillis = getTimestamp("createdAt")?.toDate()?.time ?: 0L,
            expiresAtMillis = getTimestamp("expiresAt")?.toDate()?.time ?: 0L,
            cancelledAtMillis = getTimestamp("cancelledAt")?.toDate()?.time,
            completedAtMillis = getTimestamp("completedAt")?.toDate()?.time,
        )
    }
}
