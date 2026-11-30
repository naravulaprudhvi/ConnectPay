package com.connectpay.app.feature.notifications.data

import android.content.Context
import android.util.Log
import com.connectpay.app.BuildConfig
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

/**
 * Registers, refreshes, and detaches the device's FCM token under
 * `users/{uid}/fcmTokens/{tokenHash}` without logging the raw token.
 */
class FcmTokenManager(
    private val context: Context,
    private val firebase: FirebaseProvider,
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    suspend fun syncCurrentToken(uid: String): Result<Unit> = runCatching {
        if (!firebase.isConfigured) return@runCatching Unit
        val token = firebase.messaging.token.await()
        saveToken(uid, token)
    }.onFailure { e ->
        Log.w(TAG, "FCM token sync failed: ${e.message}")
    }

    suspend fun saveToken(uid: String, token: String) {
        if (!firebase.isConfigured || token.isBlank()) return
        val docId = hashToken(token)
        val prevUid = prefs.getString(KEY_LAST_UID, null)
        val prevHash = prefs.getString(KEY_LAST_HASH, null)

        firebase.firestore
            .collection(FirestorePaths.USERS)
            .document(uid)
            .collection(FirestorePaths.FCM_TOKENS)
            .document(docId)
            .set(
                mapOf(
                    "token" to token,
                    "platform" to "android",
                    "appVersion" to BuildConfig.VERSION_NAME,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            .await()

        // Remove stale rotated token doc for the same user if token rotated while offline.
        if (prevUid == uid && !prevHash.isNullOrBlank() && prevHash != docId) {
            runCatching {
                firebase.firestore
                    .collection(FirestorePaths.USERS)
                    .document(uid)
                    .collection(FirestorePaths.FCM_TOKENS)
                    .document(prevHash)
                    .delete()
                    .await()
            }.onFailure { err ->
                Log.w(TAG, "Failed to prune previous rotated FCM token hash=$prevHash: ${err.message}")
            }
        }

        prefs.edit()
            .putString(KEY_LAST_TOKEN_PREFIX, token.take(8) + "...")
            .putLong(KEY_LAST_SYNC_MILLIS, System.currentTimeMillis())
            .putString(KEY_LAST_UID, uid)
            .putString(KEY_LAST_HASH, docId)
            .apply()
        Log.i(TAG, "FCM token registered for uid=$uid (hash=$docId)")
    }

    suspend fun removeCurrentToken(uid: String) {
        if (!firebase.isConfigured) return
        val liveToken = runCatching { firebase.messaging.token.await() }
            .onFailure { err -> Log.w(TAG, "Failed to read FCM token on sign-out: ${err.message}") }
            .getOrNull()
        val docId = liveToken?.takeIf { it.isNotBlank() }?.let(::hashToken)
            ?: prefs.getString(KEY_LAST_HASH, null)

        if (!docId.isNullOrBlank()) {
            runCatching {
                firebase.firestore
                    .collection(FirestorePaths.USERS)
                    .document(uid)
                    .collection(FirestorePaths.FCM_TOKENS)
                    .document(docId)
                    .delete()
                    .await()
                Log.i(TAG, "FCM token removed for uid=$uid (hash=$docId)")
            }.onFailure { err ->
                Log.w(TAG, "Failed to delete FCM token on sign-out for uid=$uid: ${err.message}")
            }
        }

        prefs.edit()
            .remove(KEY_LAST_TOKEN_PREFIX)
            .remove(KEY_LAST_SYNC_MILLIS)
            .remove(KEY_LAST_UID)
            .remove(KEY_LAST_HASH)
            .apply()
    }

    fun getLastSyncInfo(): Pair<String?, Long?> {
        val prefix = prefs.getString(KEY_LAST_TOKEN_PREFIX, null)
        val ts = prefs.getLong(KEY_LAST_SYNC_MILLIS, 0L).takeIf { it > 0L }
        return prefix to ts
    }

    private fun hashToken(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    private companion object {
        const val TAG = "ConnectPayFCM"
        const val PREFS_NAME = "connectpay_fcm_meta"
        const val KEY_LAST_TOKEN_PREFIX = "last_prefix"
        const val KEY_LAST_SYNC_MILLIS = "last_sync_millis"
        const val KEY_LAST_UID = "last_uid"
        const val KEY_LAST_HASH = "last_hash"
    }
}
