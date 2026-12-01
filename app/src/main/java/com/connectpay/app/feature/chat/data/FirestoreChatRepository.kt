package com.connectpay.app.feature.chat.data

import android.net.Uri
import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.StoragePaths
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.ConversationType
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import com.connectpay.app.feature.notifications.data.NotificationBackendClient
import com.connectpay.app.navigation.Routes
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.UUID

class FirestoreChatRepository(
    private val firebase: FirebaseProvider,
    private val notificationBackendClient: NotificationBackendClient? = null,
) : ChatRepository {

    override fun observeConversations(userId: String): Flow<List<Conversation>> {
        if (!firebase.isConfigured) return flowOf(emptyList())
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.CONVERSATIONS)
                .whereArrayContains("participantIds", userId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty()
                        .mapNotNull { it.toConversation() }
                        .sortedByDescending { it.updatedAtMillis ?: 0L }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeConversation(conversationId: String): Flow<Conversation?> {
        if (!firebase.isConfigured) return flowOf(null)
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.CONVERSATIONS)
                .document(conversationId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    trySend(snapshot?.toConversation())
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        if (!firebase.isConfigured) return flowOf(emptyList())
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.CONVERSATIONS)
                .document(conversationId)
                .collection(FirestorePaths.MESSAGES)
                .orderBy("sentAt", Query.Direction.ASCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val now = System.currentTimeMillis()
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        val senderId = doc.getString("senderId") ?: return@mapNotNull null
                        val receiverId = doc.getString("receiverId") ?: ""
                        val content = doc.getString("text")
                            ?: doc.getString("content")
                            ?: return@mapNotNull null
                        val sentAt = doc.getTimestamp("sentAt")?.toDate()?.time
                        val deliveredAt = doc.getTimestamp("deliveredAt")?.toDate()?.time
                        val readAt = doc.getTimestamp("readAt")?.toDate()?.time
                        val expiresAt = doc.getTimestamp("expiresAt")?.toDate()?.time
                            ?: sentAt?.plus(FIFTEEN_DAYS_MILLIS)
                        if (expiresAt != null && expiresAt <= now) {
                            return@mapNotNull null
                        }
                        val rawStatus = doc.getString("status")?.uppercase(Locale.US) ?: "SENT"
                        val status = runCatching { MessageStatus.valueOf(rawStatus) }
                            .getOrDefault(MessageStatus.SENT)

                        val deliveredBy = doc.readTimestampMap("deliveredBy")
                        val readBy = doc.readTimestampMap("readBy")
                        @Suppress("UNCHECKED_CAST")
                        val deletedForMap = doc.get("deletedFor") as? Map<String, Any?>
                        val deletedFor = deletedForMap
                            ?.entries
                            ?.mapNotNull { (uid, flag) -> if (flag == true) uid else null }
                            ?.toSet()
                            .orEmpty()
                        val deletedForEveryone = doc.getBoolean("deletedForEveryone") == true
                        val deletedAt = doc.getTimestamp("deletedAt")?.toDate()?.time

                        Message(
                            id = doc.id,
                            conversationId = conversationId,
                            senderId = senderId,
                            receiverId = receiverId,
                            content = if (deletedForEveryone) Message.DELETED_FOR_EVERYONE_PLACEHOLDER else content,
                            sentAtMillis = sentAt,
                            deliveredAtMillis = deliveredAt,
                            readAtMillis = readAt,
                            deliveredBy = deliveredBy,
                            readBy = readBy,
                            expiresAtMillis = expiresAt,
                            status = status,
                            imageUrl = if (deletedForEveryone) null else doc.getString("imageUrl"),
                            deletedFor = deletedFor,
                            deletedForEveryone = deletedForEveryone,
                            deletedAtMillis = deletedAt,
                        )
                    }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun getOrCreateConversation(
        currentUserId: String,
        otherUserId: String,
    ): Result<String> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        require(currentUserId != otherUserId) { "Cannot start a conversation with yourself." }
        val cid = Routes.conversationIdFor(currentUserId, otherUserId)
        val docRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(cid)
        val existing = docRef.get().await()
        if (!existing.exists()) {
            val participants = listOf(currentUserId, otherUserId).sorted()
            docRef.set(
                mapOf(
                    "type" to "direct",
                    "participantIds" to participants,
                    "lastMessagePreview" to null,
                    "lastMessageSenderId" to null,
                    "unreadCounts" to participants.associateWith { 0L },
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        }
        cid
    }

    override suspend fun createGroupConversation(
        title: String,
        creatorId: String,
        memberIds: List<String>,
    ): Result<String> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val cleanTitle = title.trim()
        require(cleanTitle.length in 2..40) { "Group name must be 2-40 characters." }
        val participants = (listOf(creatorId) + memberIds).distinct()
        require(participants.size >= 2) { "Select at least one other member." }

        val docRef = firebase.firestore
            .collection(FirestorePaths.CONVERSATIONS)
            .document("grp_${UUID.randomUUID().toString().replace("-", "").take(16)}")
        docRef.set(
            mapOf(
                "type" to "group",
                "title" to cleanTitle,
                "createdBy" to creatorId,
                "adminIds" to listOf(creatorId),
                "participantIds" to participants,
                "lastMessagePreview" to "Group created",
                "lastMessageSenderId" to creatorId,
                "unreadCounts" to participants.associateWith { 0L },
                "updatedAt" to FieldValue.serverTimestamp(),
                "createdAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        docRef.id
    }

    override suspend fun sendMessage(
        conversationId: String,
        receiverId: String,
        content: String,
        imageUri: Uri?,
        isGroup: Boolean,
    ): Result<Unit> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val senderId = checkNotNull(firebase.auth.currentUser?.uid) { "User is not signed in." }
        val cleanText = content.trim()
        require(cleanText.isNotEmpty() || imageUri != null) { "Message cannot be empty." }

        val convRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(conversationId)
        val convSnap = convRef.get().await()
        val recipientIds: List<String> = if (!convSnap.exists()) {
            require(!isGroup) { "Group conversation not found." }
            val participants = listOf(senderId, receiverId).sorted()
            convRef.set(
                mapOf(
                    "type" to "direct",
                    "participantIds" to participants,
                    "lastMessagePreview" to null,
                    "lastMessageSenderId" to null,
                    "unreadCounts" to participants.associateWith { 0L },
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            listOf(receiverId)
        } else if (isGroup) {
            @Suppress("UNCHECKED_CAST")
            (convSnap.get("participantIds") as? List<*>)
                ?.mapNotNull { it as? String }
                ?.filter { it.isNotBlank() && it != senderId }
                .orEmpty()
        } else {
            listOf(receiverId).filter { it.isNotBlank() && it != senderId }
        }

        val uploadedImageUrl = if (imageUri != null) {
            val fileRef = firebase.storage.reference
                .child("${StoragePaths.CHAT_MEDIA}/$conversationId/${UUID.randomUUID()}.jpg")
            fileRef.putFile(imageUri).await()
            fileRef.downloadUrl.await().toString()
        } else {
            null
        }

        val finalContent = if (cleanText.isNotEmpty()) cleanText else "Sent a photo"
        val msgRef = convRef.collection(FirestorePaths.MESSAGES).document()
        val messageData = hashMapOf<String, Any?>(
            "messageId" to msgRef.id,
            "conversationId" to conversationId,
            "senderId" to senderId,
            "receiverId" to if (isGroup) "" else receiverId,
            "text" to finalContent.take(2000),
            "content" to finalContent.take(2000),
            "sentAt" to FieldValue.serverTimestamp(),
            "deliveredAt" to null,
            "readAt" to null,
            "status" to "sent",
            "imageUrl" to uploadedImageUrl,
        )

        val convUpdates = mutableMapOf<String, Any>(
            "lastMessagePreview" to finalContent.take(80),
            "lastMessageSenderId" to senderId,
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        for (uid in recipientIds) {
            convUpdates["unreadCounts.$uid"] = FieldValue.increment(1L)
        }

        val batch = firebase.firestore.batch()
        batch.set(msgRef, messageData)
        batch.update(convRef, convUpdates)
        batch.commit().await()
        notificationBackendClient?.notifyChatMessageAsync(conversationId, msgRef.id)
        Unit
    }

    override suspend fun markMessagesAsDelivered(
        conversationId: String,
        messageIds: List<String>,
        currentUserId: String,
        isGroup: Boolean,
    ): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured || messageIds.isEmpty()) return@suspendRunCatching Unit
        val messagesRef = firebase.firestore
            .collection(FirestorePaths.CONVERSATIONS)
            .document(conversationId)
            .collection(FirestorePaths.MESSAGES)

        messageIds.distinct().chunked(25).forEach { chunk ->
            firebase.firestore.runTransaction { tx ->
                val refs = chunk.map { messagesRef.document(it) }
                val snaps = refs.map { tx.get(it) }
                for (snap in snaps) {
                    if (!snap.exists()) continue
                    val senderId = snap.getString("senderId") ?: continue
                    if (senderId == currentUserId) continue

                    if (isGroup) {
                        @Suppress("UNCHECKED_CAST")
                        val deliveredBy = snap.get("deliveredBy") as? Map<String, Any?>
                        @Suppress("UNCHECKED_CAST")
                        val readBy = snap.get("readBy") as? Map<String, Any?>
                        if (deliveredBy?.containsKey(currentUserId) != true &&
                            readBy?.containsKey(currentUserId) != true
                        ) {
                            tx.update(snap.reference, "deliveredBy.$currentUserId", FieldValue.serverTimestamp())
                        }
                    } else {
                        val receiverId = snap.getString("receiverId")
                        val status = snap.getString("status")?.lowercase(Locale.US) ?: "sent"
                        if (receiverId == currentUserId && status == "sent") {
                            tx.update(
                                snap.reference,
                                mapOf(
                                    "status" to "delivered",
                                    "deliveredAt" to FieldValue.serverTimestamp(),
                                ),
                            )
                        }
                    }
                }
            }.await()
        }
        Unit
    }

    override suspend fun markMessagesAsRead(
        conversationId: String,
        messageIds: List<String>,
        currentUserId: String,
        isGroup: Boolean,
    ): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured || messageIds.isEmpty()) return@suspendRunCatching Unit
        val convRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(conversationId)
        val messagesRef = convRef.collection(FirestorePaths.MESSAGES)

        messageIds.distinct().chunked(25).forEach { chunk ->
            firebase.firestore.runTransaction { tx ->
                val convSnap = tx.get(convRef)
                val refs = chunk.map { messagesRef.document(it) }
                val snaps = refs.map { tx.get(it) }

                var newlyReadCount = 0L
                for (snap in snaps) {
                    if (!snap.exists()) continue
                    val senderId = snap.getString("senderId") ?: continue
                    if (senderId == currentUserId) continue

                    if (isGroup) {
                        @Suppress("UNCHECKED_CAST")
                        val readBy = snap.get("readBy") as? Map<String, Any?>
                        if (readBy?.containsKey(currentUserId) == true) continue
                        @Suppress("UNCHECKED_CAST")
                        val deliveredBy = snap.get("deliveredBy") as? Map<String, Any?>
                        val updates = mutableMapOf<String, Any>(
                            "readBy.$currentUserId" to FieldValue.serverTimestamp(),
                        )
                        if (deliveredBy?.containsKey(currentUserId) != true) {
                            updates["deliveredBy.$currentUserId"] = FieldValue.serverTimestamp()
                        }
                        tx.update(snap.reference, updates)
                        newlyReadCount++
                    } else {
                        val receiverId = snap.getString("receiverId")
                        val status = snap.getString("status")?.lowercase(Locale.US) ?: "sent"
                        if (receiverId != currentUserId || status == "read") continue

                        val updates = mutableMapOf<String, Any>(
                            "status" to "read",
                            "readAt" to FieldValue.serverTimestamp(),
                        )
                        if (snap.getTimestamp("deliveredAt") == null) {
                            updates["deliveredAt"] = FieldValue.serverTimestamp()
                        }
                        tx.update(snap.reference, updates)
                        newlyReadCount++
                    }
                }

                if (convSnap.exists()) {
                    @Suppress("UNCHECKED_CAST")
                    val unreadMap = convSnap.get("unreadCounts") as? Map<String, Any?>
                    val currentUnread = (unreadMap?.get(currentUserId) as? Number)?.toLong() ?: 0L
                    if (currentUnread > 0L) {
                        tx.update(convRef, "unreadCounts.$currentUserId", 0L)
                    }
                }
            }.await()
        }
        Unit
    }

    override suspend fun clearUnreadCount(
        conversationId: String,
        currentUserId: String,
    ): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured || conversationId.isBlank() || currentUserId.isBlank()) {
            return@suspendRunCatching Unit
        }
        val convRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(conversationId)
        convRef.update("unreadCounts.$currentUserId", 0L).await()
        Unit
    }

    override suspend fun acknowledgePendingDeliveriesForConversation(
        conversation: Conversation,
        currentUserId: String,
    ): Result<Int> = suspendRunCatching {
        if (!firebase.isConfigured || currentUserId.isBlank()) return@suspendRunCatching 0
        val messagesRef = firebase.firestore
            .collection(FirestorePaths.CONVERSATIONS)
            .document(conversation.id)
            .collection(FirestorePaths.MESSAGES)

        val isGroup = conversation.type == ConversationType.GROUP
        val pendingIds = if (isGroup) {
            val snap = messagesRef
                .orderBy("sentAt", Query.Direction.DESCENDING)
                .limit(20)
                .get()
                .await()
            snap.documents.mapNotNull { doc ->
                val senderId = doc.getString("senderId") ?: return@mapNotNull null
                if (senderId == currentUserId) return@mapNotNull null
                @Suppress("UNCHECKED_CAST")
                val deliveredBy = doc.get("deliveredBy") as? Map<String, Any?>
                @Suppress("UNCHECKED_CAST")
                val readBy = doc.get("readBy") as? Map<String, Any?>
                if (deliveredBy?.containsKey(currentUserId) == true ||
                    readBy?.containsKey(currentUserId) == true
                ) {
                    null
                } else {
                    doc.id
                }
            }
        } else {
            val snap = messagesRef
                .whereEqualTo("status", "sent")
                .limit(30)
                .get()
                .await()
            snap.documents.mapNotNull { doc ->
                val senderId = doc.getString("senderId") ?: return@mapNotNull null
                val receiverId = doc.getString("receiverId") ?: return@mapNotNull null
                if (senderId != currentUserId && receiverId == currentUserId) doc.id else null
            }
        }

        if (pendingIds.isNotEmpty()) {
            markMessagesAsDelivered(
                conversationId = conversation.id,
                messageIds = pendingIds,
                currentUserId = currentUserId,
                isGroup = isGroup,
            ).getOrThrow()
        }
        pendingIds.size
    }

    override suspend fun deleteMessageForMe(
        conversationId: String,
        messageId: String,
        currentUserId: String,
    ): Result<Unit> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        firebase.firestore
            .collection(FirestorePaths.CONVERSATIONS)
            .document(conversationId)
            .collection(FirestorePaths.MESSAGES)
            .document(messageId)
            .update("deletedFor.$currentUserId", true)
            .await()
        Unit
    }

    override suspend fun clearChatHistoryForMe(
        conversationId: String,
        currentUserId: String,
    ): Result<Int> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val convRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(conversationId)
        val snap = convRef.collection(FirestorePaths.MESSAGES).get().await()
        val toHide = snap.documents.filter { doc ->
            @Suppress("UNCHECKED_CAST")
            val deletedFor = doc.get("deletedFor") as? Map<String, Any?>
            deletedFor?.get(currentUserId) != true
        }
        toHide.chunked(400).forEach { chunk ->
            val batch = firebase.firestore.batch()
            chunk.forEach { doc -> batch.update(doc.reference, "deletedFor.$currentUserId", true) }
            batch.commit().await()
        }
        convRef.update("unreadCounts.$currentUserId", 0L).await()
        toHide.size
    }

    override suspend fun deleteMessageForEveryone(
        conversationId: String,
        messageId: String,
        currentUserId: String,
        isGroup: Boolean,
    ): Result<Unit> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val convRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(conversationId)
        val messagesRef = convRef.collection(FirestorePaths.MESSAGES)
        val msgRef = messagesRef.document(messageId)

        val latestMessageId = runCatching {
            messagesRef
                .orderBy("sentAt", Query.Direction.DESCENDING)
                .limit(1)
                .get()
                .await()
                .documents
                .firstOrNull()
                ?.id
        }.getOrNull()

        firebase.firestore.runTransaction { tx ->
            val convSnap = tx.get(convRef)
            val msgSnap = tx.get(msgRef)
            if (!msgSnap.exists()) return@runTransaction
            val senderId = msgSnap.getString("senderId")
            require(senderId == currentUserId) { "Only the sender can delete a message for everyone." }
            if (msgSnap.getBoolean("deletedForEveryone") == true) return@runTransaction

            tx.update(
                msgRef,
                mapOf(
                    "content" to Message.DELETED_FOR_EVERYONE_PLACEHOLDER,
                    "text" to Message.DELETED_FOR_EVERYONE_PLACEHOLDER,
                    "imageUrl" to null,
                    "deletedForEveryone" to true,
                    "deletedAt" to FieldValue.serverTimestamp(),
                ),
            )

            if (convSnap.exists()) {
                val convUpdates = mutableMapOf<String, Any>()
                if (latestMessageId == messageId) {
                    convUpdates["lastMessagePreview"] = Message.DELETED_FOR_EVERYONE_PLACEHOLDER
                    convUpdates["updatedAt"] = FieldValue.serverTimestamp()
                }
                @Suppress("UNCHECKED_CAST")
                val unreadMap = convSnap.get("unreadCounts") as? Map<String, Any?>
                if (isGroup) {
                    @Suppress("UNCHECKED_CAST")
                    val participants = (convSnap.get("participantIds") as? List<*>)
                        ?.mapNotNull { it as? String }
                        .orEmpty()
                    @Suppress("UNCHECKED_CAST")
                    val readBy = msgSnap.get("readBy") as? Map<String, Any?>
                    for (uid in participants) {
                        if (uid != currentUserId && readBy?.containsKey(uid) != true) {
                            val currentUnread = (unreadMap?.get(uid) as? Number)?.toLong() ?: 0L
                            if (currentUnread > 0L) {
                                convUpdates["unreadCounts.$uid"] = (currentUnread - 1L).coerceAtLeast(0L)
                            }
                        }
                    }
                } else {
                    val receiverId = msgSnap.getString("receiverId")
                    val status = msgSnap.getString("status")?.lowercase(Locale.US) ?: "sent"
                    if (!receiverId.isNullOrBlank() && receiverId != currentUserId && status != "read") {
                        val currentUnread = (unreadMap?.get(receiverId) as? Number)?.toLong() ?: 0L
                        if (currentUnread > 0L) {
                            convUpdates["unreadCounts.$receiverId"] = (currentUnread - 1L).coerceAtLeast(0L)
                        }
                    }
                }
                if (convUpdates.isNotEmpty()) {
                    tx.update(convRef, convUpdates)
                }
            }
        }.await()
        Unit
    }

    private fun DocumentSnapshot.readTimestampMap(field: String): Map<String, Long> {
        @Suppress("UNCHECKED_CAST")
        val raw = get(field) as? Map<String, Any?> ?: return emptyMap()
        return raw.mapNotNull { (uid, value) ->
            val ts = (value as? Timestamp)?.toDate()?.time ?: return@mapNotNull null
            uid to ts
        }.toMap()
    }

    private fun DocumentSnapshot.toConversation(): Conversation? {
        if (!exists()) return null
        @Suppress("UNCHECKED_CAST")
        val participants = (get("participantIds") as? List<*>)
            ?.mapNotNull { it as? String }
            ?: return null
        val type = if (getString("type") == "group") ConversationType.GROUP else ConversationType.DIRECT
        @Suppress("UNCHECKED_CAST")
        val admins = (get("adminIds") as? List<*>)?.mapNotNull { it as? String }.orEmpty()
        @Suppress("UNCHECKED_CAST")
        val rawUnread = (get("unreadCounts") as? Map<String, Any?>).orEmpty()
        val unreadCounts = rawUnread.mapNotNull { (uid, value) ->
            val count = (value as? Number)?.toInt()?.coerceAtLeast(0) ?: return@mapNotNull null
            uid to count
        }.toMap()

        return Conversation(
            id = id,
            participantIds = participants,
            type = type,
            title = getString("title"),
            createdBy = getString("createdBy"),
            adminIds = admins,
            lastMessagePreview = getString("lastMessagePreview"),
            lastMessageSenderId = getString("lastMessageSenderId"),
            unreadCounts = unreadCounts,
            updatedAtMillis = getTimestamp("updatedAt")?.toDate()?.time
                ?: getTimestamp("createdAt")?.toDate()?.time,
        )
    }

    private companion object {
        const val FIFTEEN_DAYS_MILLIS = 15L * 24L * 60L * 60L * 1000L
    }
}
