package com.connectpay.app.feature.notifications.data

import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.feature.notifications.domain.NotificationRepository
import com.connectpay.app.feature.notifications.domain.model.AppNotification
import com.connectpay.app.feature.notifications.domain.model.NotificationType
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Locale

class FirestoreNotificationRepository(private val firebase: FirebaseProvider) : NotificationRepository {

    override fun observeNotifications(userId: String): Flow<List<AppNotification>> {
        if (!firebase.isConfigured) return flowOf(emptyList())
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.USERS)
                .document(userId)
                .collection(FirestorePaths.NOTIFICATIONS)
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents.orEmpty().mapNotNull { doc ->
                        val typeStr = doc.getString("type")?.uppercase(Locale.US) ?: return@mapNotNull null
                        val type = runCatching { NotificationType.valueOf(typeStr) }.getOrNull()
                            ?: return@mapNotNull null
                        if (!isFeedEligibleType(type)) {
                            return@mapNotNull null
                        }
                        AppNotification(
                            id = doc.id,
                            type = type,
                            title = doc.getString("title") ?: "Notification",
                            body = doc.getString("body") ?: "",
                            createdAtMillis = doc.getTimestamp("createdAt")?.toDate()?.time ?: 0L,
                            isRead = doc.getBoolean("read") ?: false,
                            relatedId = doc.getString("relatedId"),
                        )
                    }
                    trySend(list)
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun markAsRead(notificationId: String): Result<Unit> = suspendRunCatching {
        val uid = firebase.auth.currentUser?.uid ?: error("Not signed in.")
        firebase.firestore
            .collection(FirestorePaths.USERS)
            .document(uid)
            .collection(FirestorePaths.NOTIFICATIONS)
            .document(notificationId)
            .update("read", true)
            .await()
        Unit
    }

    override suspend fun markAllAsRead(userId: String): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured) return@suspendRunCatching Unit
        val unread = firebase.firestore
            .collection(FirestorePaths.USERS)
            .document(userId)
            .collection(FirestorePaths.NOTIFICATIONS)
            .whereEqualTo("read", false)
            .get()
            .await()
        if (unread.isEmpty) return@suspendRunCatching Unit
        unread.documents.chunked(400).forEach { chunk ->
            val batch = firebase.firestore.batch()
            chunk.forEach { doc -> batch.update(doc.reference, "read", true) }
            batch.commit().await()
        }
        Unit
    }

    companion object {
        // Chat messages belong in conversations/unread badges, never in the Notifications page feed.
        internal fun isFeedEligibleType(type: NotificationType): Boolean =
            type != NotificationType.NEW_MESSAGE && type != NotificationType.GROUP_MESSAGE
    }
}
