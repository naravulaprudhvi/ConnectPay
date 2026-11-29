package com.connectpay.app.feature.chat.data

import android.net.Uri
import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.StoragePaths
import com.connectpay.app.feature.chat.domain.ChatRepository
import com.connectpay.app.feature.chat.domain.model.Conversation
import com.connectpay.app.feature.chat.domain.model.Message
import com.connectpay.app.feature.chat.domain.model.MessageStatus
import com.connectpay.app.navigation.Routes
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.UUID

class FirestoreChatRepository(private val firebase: FirebaseProvider) : ChatRepository {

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
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        @Suppress("UNCHECKED_CAST")
                        val participants = (doc.get("participantIds") as? List<*>)
                            ?.mapNotNull { it as? String }
                            ?: return@mapNotNull null
                        Conversation(
                            id = doc.id,
                            participantIds = participants,
                            lastMessagePreview = doc.getString("lastMessagePreview"),
                            updatedAtMillis = doc.getTimestamp("updatedAt")?.toDate()?.time
                                ?: doc.getTimestamp("createdAt")?.toDate()?.time,
                        )
                    }.sortedByDescending { it.updatedAtMillis ?: 0L }
                    trySend(list)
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
                        val receiverId = doc.getString("receiverId") ?: return@mapNotNull null
                        val content = doc.getString("content") ?: return@mapNotNull null
                        val sentAt = doc.getTimestamp("sentAt")?.toDate()?.time
                        val expiresAt = doc.getTimestamp("expiresAt")?.toDate()?.time
                            ?: sentAt?.plus(FIFTEEN_DAYS_MILLIS)
                        // Hide expired messages on the client even before the scheduled cleanup runs.
                        if (expiresAt != null && expiresAt <= now) {
                            return@mapNotNull null
                        }
                        val rawStatus = doc.getString("status")?.uppercase(Locale.US) ?: "SENT"
                        val status = runCatching { MessageStatus.valueOf(rawStatus) }
                            .getOrDefault(MessageStatus.SENT)
                        Message(
                            id = doc.id,
                            conversationId = conversationId,
                            senderId = senderId,
                            receiverId = receiverId,
                            content = content,
                            sentAtMillis = sentAt,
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
                    "participantIds" to participants,
                    "lastMessagePreview" to null,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        }
        cid
    }

    override suspend fun sendMessage(
        conversationId: String,
        receiverId: String,
        content: String,
        imageUri: Uri?,
    ): Result<Unit> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val senderId = checkNotNull(firebase.auth.currentUser?.uid) { "User is not signed in." }
        val cleanText = content.trim()
        require(cleanText.isNotEmpty() || imageUri != null) { "Message cannot be empty." }

        val convRef = firebase.firestore.collection(FirestorePaths.CONVERSATIONS).document(conversationId)
        val convSnap = convRef.get().await()
        if (!convSnap.exists()) {
            val participants = listOf(senderId, receiverId).sorted()
            convRef.set(
                mapOf(
                    "participantIds" to participants,
                    "lastMessagePreview" to null,
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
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
        val messageData = hashMapOf<String, Any?>(
            "senderId" to senderId,
            "receiverId" to receiverId,
            "content" to finalContent.take(2000),
            "sentAt" to FieldValue.serverTimestamp(),
            "status" to "sent",
            "imageUrl" to uploadedImageUrl,
        )

        val msgRef = convRef.collection(FirestorePaths.MESSAGES).document()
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
        Unit
    }

    override suspend fun markConversationDelivered(conversationId: String, currentUserId: String): Result<Unit> =
        updateIncomingStatus(conversationId, currentUserId, targetStatus = "delivered", fromStatuses = setOf("sent"))

    override suspend fun markConversationRead(conversationId: String, currentUserId: String): Result<Unit> =
        updateIncomingStatus(conversationId, currentUserId, targetStatus = "read", fromStatuses = setOf("sent", "delivered"))

    private suspend fun updateIncomingStatus(
        conversationId: String,
        currentUserId: String,
        targetStatus: String,
        fromStatuses: Set<String>,
    ): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured) return@suspendRunCatching Unit
        val snap = firebase.firestore
            .collection(FirestorePaths.CONVERSATIONS)
            .document(conversationId)
            .collection(FirestorePaths.MESSAGES)
            .whereEqualTo("receiverId", currentUserId)
            .get()
            .await()

        val toUpdate = snap.documents.filter { doc ->
            val currentStatus = doc.getString("status")?.lowercase(Locale.US) ?: "sent"
            currentStatus in fromStatuses
        }
        if (toUpdate.isEmpty()) return@suspendRunCatching Unit

        toUpdate.chunked(400).forEach { chunk ->
            val batch = firebase.firestore.batch()
            chunk.forEach { doc -> batch.update(doc.reference, "status", targetStatus) }
            batch.commit().await()
        }
        Unit
    }

    private companion object {
        const val FIFTEEN_DAYS_MILLIS = 15L * 24L * 60L * 60L * 1000L
    }
}
