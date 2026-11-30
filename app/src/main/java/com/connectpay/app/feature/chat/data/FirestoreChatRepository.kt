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
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .limit(50)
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
                .limitToLast(100)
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
                        val readAt = doc.getTimestamp("readAt")?.toDate()?.time
                        val expiresAt = doc.getTimestamp("expiresAt")?.toDate()?.time
                            ?: sentAt?.plus(FIFTEEN_DAYS_MILLIS)
                        if (expiresAt != null && expiresAt <= now) {
                            return@mapNotNull null
                        }
                        val rawStatus = doc.getString("status")?.uppercase(Locale.US) ?: "SENT"
                        val status = runCatching { MessageStatus.valueOf(rawStatus) }
                            .getOrDefault(MessageStatus.SENT)

                        @Suppress("UNCHECKED_CAST")
                        val rawReadBy = doc.get("readBy") as? Map<String, Any?>
                        val readBy = rawReadBy.orEmpty().mapNotNull { (uid, value) ->
                            val ts = (value as? Timestamp)?.toDate()?.time ?: return@mapNotNull null
                            uid to ts
                        }.toMap()

                        Message(
                            id = doc.id,
                            conversationId = conversationId,
                            senderId = senderId,
                            receiverId = receiverId,
                            content = content,
                            sentAtMillis = sentAt,
                            readAtMillis = readAt,
                            readBy = readBy,
                            expiresAtMillis = expiresAt,
                            status = status,
                            imageUrl = doc.getString("imageUrl"),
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
        if (!isGroup) {
            val convSnap = convRef.get().await()
            if (!convSnap.exists()) {
                val participants = listOf(senderId, receiverId).sorted()
                convRef.set(
                    mapOf(
                        "type" to "direct",
                        "participantIds" to participants,
                        "lastMessagePreview" to null,
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "createdAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            }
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
            "readAt" to null,
            "status" to "sent",
            "imageUrl" to uploadedImageUrl,
        )

        val batch = firebase.firestore.batch()
        batch.set(msgRef, messageData)
        batch.update(
            convRef,
            mapOf(
                "lastMessagePreview" to finalContent.take(80),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit().await()
        notificationBackendClient?.notifyChatMessageAsync(conversationId, msgRef.id)
        Unit
    }

    override suspend fun markMessagesAsRead(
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

        messageIds.distinct().chunked(400).forEach { chunk ->
            val batch = firebase.firestore.batch()
            chunk.forEach { mid ->
                val ref = messagesRef.document(mid)
                if (isGroup) {
                    batch.update(ref, "readBy.$currentUserId", FieldValue.serverTimestamp())
                } else {
                    batch.update(
                        ref,
                        mapOf(
                            "status" to "read",
                            "readAt" to FieldValue.serverTimestamp(),
                        ),
                    )
                }
            }
            batch.commit().await()
        }
        Unit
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
        return Conversation(
            id = id,
            participantIds = participants,
            type = type,
            title = getString("title"),
            createdBy = getString("createdBy"),
            adminIds = admins,
            lastMessagePreview = getString("lastMessagePreview"),
            updatedAtMillis = getTimestamp("updatedAt")?.toDate()?.time
                ?: getTimestamp("createdAt")?.toDate()?.time,
        )
    }

    private companion object {
        const val FIFTEEN_DAYS_MILLIS = 15L * 24L * 60L * 60L * 1000L
    }
}
