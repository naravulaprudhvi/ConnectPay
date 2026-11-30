package com.connectpay.app.feature.home.data

import android.net.Uri
import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.StoragePaths
import com.connectpay.app.feature.authentication.data.toUserProfile
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.home.domain.UserRepository
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class FirestoreUserRepository(private val firebase: FirebaseProvider) : UserRepository {

    private val cache = ConcurrentHashMap<String, UserProfile>()

    override fun observeRegisteredUsers(excludeUid: String?): Flow<List<UserProfile>> {
        if (!firebase.isConfigured) return flowOf(emptyList())
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.USERS)
                .limit(100)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val users = snapshot?.documents
                        .orEmpty()
                        .mapNotNull { it.toUserProfile() }
                        .onEach { cache[it.uid] = it }
                        .filter { it.uid != excludeUid }
                        .sortedBy { it.username.lowercase(Locale.US) }
                    trySend(users)
                }
            awaitClose { reg.remove() }
        }
    }

    override fun observeUser(uid: String): Flow<UserProfile?> {
        if (!firebase.isConfigured) return flowOf(null)
        return callbackFlow {
            val reg = firebase.firestore
                .collection(FirestorePaths.USERS)
                .document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val profile = snapshot?.toUserProfile()
                    if (profile != null) cache[profile.uid] = profile
                    trySend(profile)
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun getUsersByIds(uids: Set<String>): Map<String, UserProfile> {
        if (!firebase.isConfigured || uids.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, UserProfile>()
        val missing = mutableListOf<String>()
        for (uid in uids) {
            val cached = cache[uid]
            if (cached != null) {
                result[uid] = cached
            } else {
                missing += uid
            }
        }
        for (uid in missing) {
            runCatching {
                firebase.firestore.collection(FirestorePaths.USERS).document(uid).get().await()
            }.getOrNull()?.toUserProfile()?.let { profile ->
                cache[profile.uid] = profile
                result[profile.uid] = profile
            }
        }
        return result
    }

    override suspend fun updateProfile(uid: String, username: String, photoUrl: String?): Result<Unit> =
        suspendRunCatching {
            check(firebase.isConfigured) { "Firebase is not configured." }
            val clean = username.trim()
            val updates = mutableMapOf<String, Any?>(
                "username" to clean,
                "usernameLower" to clean.lowercase(Locale.US),
            )
            if (photoUrl != null) {
                updates["photoUrl"] = photoUrl
            }
            firebase.firestore
                .collection(FirestorePaths.USERS)
                .document(uid)
                .update(updates)
                .await()

            runCatching {
                firebase.auth.currentUser?.updateProfile(
                    UserProfileChangeRequest.Builder()
                        .setDisplayName(clean)
                        .apply { if (photoUrl != null) setPhotoUri(Uri.parse(photoUrl)) }
                        .build(),
                )?.await()
            }
            cache.remove(uid)
            Unit
        }

    override suspend fun uploadProfilePhoto(uid: String, imageUri: Uri): Result<String> =
        suspendRunCatching {
            check(firebase.isConfigured) { "Firebase is not configured." }
            val ref = firebase.storage.reference
                .child("${StoragePaths.PROFILE_PHOTOS}/$uid/avatar.jpg")
            ref.putFile(imageUri).await()
            val downloadUrl = ref.downloadUrl.await().toString()
            firebase.firestore
                .collection(FirestorePaths.USERS)
                .document(uid)
                .update("photoUrl", downloadUrl)
                .await()
            runCatching {
                firebase.auth.currentUser?.updateProfile(
                    UserProfileChangeRequest.Builder()
                        .setPhotoUri(Uri.parse(downloadUrl))
                        .build(),
                )?.await()
            }
            cache.remove(uid)
            downloadUrl
        }

    override suspend fun syncNotificationPreferences(
        uid: String,
        messageNotificationsEnabled: Boolean,
        groupNotificationsEnabled: Boolean,
        paymentNotificationsEnabled: Boolean,
        requestNotificationsEnabled: Boolean,
        accountNotificationsEnabled: Boolean,
        showMessagePreviewInNotifications: Boolean,
    ): Result<Unit> = suspendRunCatching {
        if (!firebase.isConfigured) return@suspendRunCatching Unit
        firebase.firestore
            .collection(FirestorePaths.USERS)
            .document(uid)
            .update(
                mapOf(
                    "messageNotificationsEnabled" to messageNotificationsEnabled,
                    "groupNotificationsEnabled" to groupNotificationsEnabled,
                    "paymentNotificationsEnabled" to paymentNotificationsEnabled,
                    "requestNotificationsEnabled" to requestNotificationsEnabled,
                    "accountNotificationsEnabled" to accountNotificationsEnabled,
                    "showMessagePreviewInNotifications" to showMessagePreviewInNotifications,
                ),
            )
            .await()
        Unit
    }
}
