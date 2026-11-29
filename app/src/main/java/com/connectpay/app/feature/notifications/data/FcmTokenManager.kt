package com.connectpay.app.feature.notifications.data

import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

/**
 * Registers and removes the device's FCM token under `users/{uid}/fcmTokens/{tokenHash}`
 * without ever logging the raw token.
 */
class FcmTokenManager(private val firebase: FirebaseProvider) {

    suspend fun syncCurrentToken(uid: String) {
        if (!firebase.isConfigured) return
        val token = runCatching { firebase.messaging.token.await() }.getOrNull() ?: return
        saveToken(uid, token)
    }

    suspend fun saveToken(uid: String, token: String) {
        if (!firebase.isConfigured || token.isBlank()) return
        val docId = hashToken(token)
        firebase.firestore
            .collection(FirestorePaths.USERS)
            .document(uid)
            .collection(FirestorePaths.FCM_TOKENS)
            .document(docId)
            .set(
                mapOf(
                    "token" to token,
                    "platform" to "android",
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            .await()
    }

    suspend fun removeCurrentToken(uid: String) {
        if (!firebase.isConfigured) return
        val token = runCatching { firebase.messaging.token.await() }.getOrNull() ?: return
        val docId = hashToken(token)
        runCatching {
            firebase.firestore
                .collection(FirestorePaths.USERS)
                .document(uid)
                .collection(FirestorePaths.FCM_TOKENS)
                .document(docId)
                .delete()
                .await()
        }
    }

    private fun hashToken(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
