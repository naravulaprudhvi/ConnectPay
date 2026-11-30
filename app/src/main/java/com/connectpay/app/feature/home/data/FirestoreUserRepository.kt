package com.connectpay.app.feature.home.data

import android.net.Uri
import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.core.firebase.FunctionNames
import com.connectpay.app.core.firebase.StoragePaths
import com.connectpay.app.core.network.ConnectPayApiClient
import com.connectpay.app.feature.authentication.data.toUserProfile
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.connectpay.app.feature.home.domain.UserRepository
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class FirestoreUserRepository(
    private val firebase: FirebaseProvider,
    private val apiClient: ConnectPayApiClient? = null,
) : UserRepository {

    private val cache = ConcurrentHashMap<String, UserProfile>()
    private val negativeCacheUntil = ConcurrentHashMap<String, Long>()

    override fun observeRegisteredUsers(excludeUid: String?): Flow<List<UserProfile>> =
        // Public directory listing is disabled; discovery goes only through server-side exact lookup.
        flowOf(emptyList())

    override fun observeUser(uid: String): Flow<UserProfile?> {
        if (!firebase.isConfigured) return flowOf(null)
        val selfUid = firebase.auth.currentUser?.uid
        val collection = if (uid == selfUid) FirestorePaths.USERS else FirestorePaths.PUBLIC_PROFILES
        return callbackFlow {
            val reg = firebase.firestore
                .collection(collection)
                .document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        close(error)
                        return@addSnapshotListener
                    }
                    val rawProfile = snapshot?.toUserProfile()
                    val profile = rawProfile?.let {
                        if (it.uid == selfUid) it else it.copy(email = "")
                    }
                    if (profile != null) cache[profile.uid] = profile
                    trySend(profile)
                }
            awaitClose { reg.remove() }
        }
    }

    override suspend fun getUsersByIds(uids: Set<String>): Map<String, UserProfile> {
        if (!firebase.isConfigured || uids.isEmpty()) return emptyMap()
        val selfUid = firebase.auth.currentUser?.uid
        val now = System.currentTimeMillis()
        val result = mutableMapOf<String, UserProfile>()
        val missingFromCache = mutableListOf<String>()
        for (uid in uids) {
            if (uid.isBlank() || uid in SYNTHETIC_SYSTEM_IDS) continue
            val cached = cache[uid]
            if (cached != null) {
                result[uid] = if (uid == selfUid) cached else cached.copy(email = "")
            } else {
                val negUntil = negativeCacheUntil[uid]
                if (negUntil == null || negUntil <= now) {
                    missingFromCache += uid
                }
            }
        }

        val missingPublic = mutableListOf<String>()
        for (uid in missingFromCache) {
            val col = if (uid == selfUid) FirestorePaths.USERS else FirestorePaths.PUBLIC_PROFILES
            val profile = runCatching {
                firebase.firestore.collection(col).document(uid).get().await()
            }.getOrNull()?.toUserProfile()
            if (profile != null) {
                val sanitized = if (profile.uid == selfUid) profile else profile.copy(email = "")
                cache[sanitized.uid] = sanitized
                negativeCacheUntil.remove(sanitized.uid)
                result[sanitized.uid] = sanitized
            } else {
                missingPublic += uid
            }
        }

        // Backfill legacy UIDs without publicProfiles via trusted backend (never direct private users read).
        if (missingPublic.isNotEmpty()) {
            val fetched = fetchPublicProfilesFromBackend(missingPublic)
            fetched.forEach { (id, prof) ->
                val sanitized = prof.copy(email = "")
                cache[id] = sanitized
                negativeCacheUntil.remove(id)
                result[id] = sanitized
            }
            for (id in missingPublic) {
                if (id !in fetched) {
                    negativeCacheUntil[id] = now + NEGATIVE_CACHE_TTL_MS
                }
            }
        }
        return result
    }

    override suspend fun searchUserByExactIdentifier(
        query: String,
        excludeUid: String?,
    ): Result<UserProfile?> = suspendRunCatching {
        check(firebase.isConfigured) { "Firebase is not configured." }
        val clean = query.trim()
        if (clean.length < 2) return@suspendRunCatching null

        val profile = if (apiClient?.isConfigured == true) {
            val res = apiClient.postJson(
                "/api/users/lookup",
                JSONObject().apply { put("query", clean) },
            )
            if (res.optBoolean("isSelf", false)) {
                throw IllegalArgumentException("That identifier belongs to your signed-in account.")
            }
            if (!res.optBoolean("found", false)) {
                null
            } else {
                val obj = res.optJSONObject("profile")
                obj?.let {
                    UserProfile(
                        uid = it.getString("uid"),
                        username = it.getString("username"),
                        email = "",
                        photoUrl = if (it.isNull("photoUrl")) null else it.optString("photoUrl").takeIf { url -> url.isNotBlank() },
                    )
                }
            }
        } else {
            val callableRes = try {
                firebase.functions
                    .getHttpsCallable(FunctionNames.LOOKUP_USER_BY_IDENTIFIER)
                    .call(hashMapOf("query" to clean))
                    .await()
            } catch (e: Exception) {
                val msg = e.message ?: e.localizedMessage ?: ""
                if (msg.contains("NOT_FOUND", ignoreCase = true) || msg.contains("404", ignoreCase = true)) {
                    throw IllegalStateException(
                        "User search backend is unavailable. Set NOTIFICATION_BACKEND_URL in local.properties to your Render server (or deploy Firebase Functions) and rebuild.",
                        e,
                    )
                }
                throw e
            }
            @Suppress("UNCHECKED_CAST")
            val map = callableRes.data as? Map<String, Any?>
            if (map?.get("isSelf") == true) {
                throw IllegalArgumentException("That identifier belongs to your signed-in account.")
            }
            if (map?.get("found") != true) {
                null
            } else {
                @Suppress("UNCHECKED_CAST")
                val p = map["profile"] as? Map<String, Any?>
                p?.let {
                    UserProfile(
                        uid = it["uid"] as String,
                        username = it["username"] as String,
                        email = "",
                        photoUrl = it["photoUrl"] as? String,
                    )
                }
            }
        }

        val sanitized = profile?.takeIf { it.uid != excludeUid }?.copy(email = "")
        if (sanitized != null) {
            cache[sanitized.uid] = sanitized
        }
        sanitized
    }

    private suspend fun fetchPublicProfilesFromBackend(uids: List<String>): Map<String, UserProfile> {
        return runCatching {
            if (apiClient?.isConfigured == true) {
                val res = apiClient.postJson(
                    "/api/users/public-batch",
                    JSONObject().apply { put("uids", JSONArray(uids)) },
                )
                val profilesObj = res.optJSONObject("profiles") ?: return@runCatching emptyMap()
                val out = mutableMapOf<String, UserProfile>()
                val keys = profilesObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val entry = profilesObj.optJSONObject(key) ?: continue
                    out[key] = UserProfile(
                        uid = entry.getString("uid"),
                        username = entry.getString("username"),
                        email = "",
                        photoUrl = if (entry.isNull("photoUrl")) null else entry.optString("photoUrl").takeIf { it.isNotBlank() },
                    )
                }
                out
            } else {
                val res = firebase.functions
                    .getHttpsCallable(FunctionNames.GET_PUBLIC_PROFILES)
                    .call(hashMapOf("uids" to uids))
                    .await()
                @Suppress("UNCHECKED_CAST")
                val data = res.data as? Map<String, Any?>
                @Suppress("UNCHECKED_CAST")
                val map = data?.get("profiles") as? Map<String, Any?> ?: return@runCatching emptyMap()
                map.mapNotNull { (key, value) ->
                    @Suppress("UNCHECKED_CAST")
                    val p = value as? Map<String, Any?> ?: return@mapNotNull null
                    val uname = p["username"] as? String ?: return@mapNotNull null
                    key to UserProfile(
                        uid = p["uid"] as? String ?: key,
                        username = uname,
                        email = "",
                        photoUrl = p["photoUrl"] as? String,
                    )
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    override suspend fun updateProfile(uid: String, username: String, photoUrl: String?): Result<Unit> =
        suspendRunCatching {
            check(firebase.isConfigured) { "Firebase is not configured." }
            val clean = username.trim()
            val cleanLower = clean.lowercase(Locale.US)
            val updates = mutableMapOf<String, Any?>(
                "username" to clean,
                "usernameLower" to cleanLower,
            )
            if (photoUrl != null) {
                updates["photoUrl"] = photoUrl
            }

            val existingUserSnap = firebase.firestore.collection(FirestorePaths.USERS).document(uid).get().await()
            val effectivePhoto = photoUrl ?: existingUserSnap.getString("photoUrl")

            val batch = firebase.firestore.batch()
            batch.update(firebase.firestore.collection(FirestorePaths.USERS).document(uid), updates)
            batch.set(
                firebase.firestore.collection(FirestorePaths.PUBLIC_PROFILES).document(uid),
                mapOf(
                    "uid" to uid,
                    "username" to clean,
                    "usernameLower" to cleanLower,
                    "photoUrl" to effectivePhoto,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()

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

            val existingUserSnap = firebase.firestore.collection(FirestorePaths.USERS).document(uid).get().await()
            val cleanName = existingUserSnap.getString("username")?.takeIf { it.length >= 3 } ?: "ConnectPayUser"

            val batch = firebase.firestore.batch()
            batch.update(
                firebase.firestore.collection(FirestorePaths.USERS).document(uid),
                "photoUrl",
                downloadUrl,
            )
            batch.set(
                firebase.firestore.collection(FirestorePaths.PUBLIC_PROFILES).document(uid),
                mapOf(
                    "uid" to uid,
                    "username" to cleanName,
                    "usernameLower" to cleanName.lowercase(Locale.US),
                    "photoUrl" to downloadUrl,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()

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

    private companion object {
        const val NEGATIVE_CACHE_TTL_MS = 60_000L
        val SYNTHETIC_SYSTEM_IDS = setOf("SYSTEM_DEMO", "SYSTEM", "GROUP_COLLECTION")
    }
}
