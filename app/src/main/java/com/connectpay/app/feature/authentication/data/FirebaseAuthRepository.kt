package com.connectpay.app.feature.authentication.data

import android.util.Log
import com.connectpay.app.core.common.suspendRunCatching
import com.connectpay.app.core.firebase.FirebaseProvider
import com.connectpay.app.core.firebase.FirestorePaths
import com.connectpay.app.feature.authentication.domain.AuthRepository
import com.connectpay.app.feature.authentication.domain.SessionState
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.Locale

class FirebaseAuthRepository(
    private val firebase: FirebaseProvider,
    private val onAuthenticated: suspend (String) -> Unit = {},
    private val onBeforeSignOut: suspend (String) -> Unit = {},
) : AuthRepository {

    override val isFirebaseConfigured: Boolean
        get() = firebase.isConfigured

    override val currentUserId: String?
        get() = if (firebase.isConfigured) firebase.auth.currentUser?.uid else null

    override fun observeSessionState(): Flow<SessionState> {
        if (!firebase.isConfigured) return flowOf(SessionState.FirebaseNotConfigured)
        return callbackFlow {
            val auth = firebase.auth
            val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                val state = if (firebaseAuth.currentUser != null) {
                    SessionState.SignedIn
                } else {
                    SessionState.SignedOut
                }
                trySend(state)
            }
            auth.addAuthStateListener(listener)
            awaitClose { auth.removeAuthStateListener(listener) }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observeCurrentUserProfile(): Flow<UserProfile?> {
        if (!firebase.isConfigured) return flowOf(null)
        return observeSessionState().flatMapLatest { session ->
            val uid = currentUserId
            if (session != SessionState.SignedIn || uid == null) {
                flowOf(null)
            } else {
                callbackFlow {
                    val reg = firebase.firestore
                        .collection(FirestorePaths.USERS)
                        .document(uid)
                        .addSnapshotListener { snapshot, error ->
                            if (error != null) {
                                return@addSnapshotListener
                            }
                            trySend(snapshot?.toUserProfile())
                        }
                    awaitClose { reg.remove() }
                }
            }
        }
    }

    override suspend fun register(username: String, email: String, password: String): Result<Unit> =
        suspendRunCatching {
            val cleanName = username.trim()
            val cleanEmail = email.trim().lowercase(Locale.US)
            val authResult = firebase.auth
                .createUserWithEmailAndPassword(cleanEmail, password)
                .await()
            val user = checkNotNull(authResult.user) { "Account created but no user was returned." }
            val uid = user.uid

            runCatching {
                user.updateProfile(
                    UserProfileChangeRequest.Builder()
                        .setDisplayName(cleanName)
                        .build(),
                ).await()
            }

            val usernameLower = cleanName.lowercase(Locale.US)
            val indexRef = firebase.firestore
                .collection(FirestorePaths.PUBLIC_USERNAME_INDEX)
                .document(usernameLower)
            val existingIndex = runCatching { indexRef.get().await() }.getOrNull()
            val existingOwnerUid = existingIndex?.getString("uid")?.takeIf { it.isNotBlank() }
            if (existingIndex?.exists() == true && existingOwnerUid != uid) {
                runCatching { user.delete().await() }
                throw IllegalStateException("That username is already taken. Please choose a different username.")
            }

            val profile = mapOf(
                "uid" to uid,
                "username" to cleanName,
                "usernameLower" to usernameLower,
                "email" to cleanEmail,
                "photoUrl" to null,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            val publicProfile = mapOf(
                "uid" to uid,
                "username" to cleanName,
                "usernameLower" to usernameLower,
                "photoUrl" to null,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            val usernameIndex = mapOf(
                "uid" to uid,
                "username" to cleanName,
                "photoUrl" to null,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            try {
                val batch = firebase.firestore.batch()
                batch.set(firebase.firestore.collection(FirestorePaths.USERS).document(uid), profile)
                batch.set(firebase.firestore.collection(FirestorePaths.PUBLIC_PROFILES).document(uid), publicProfile)
                batch.set(
                    firebase.firestore.collection(FirestorePaths.PUBLIC_USERNAME_INDEX).document(usernameLower),
                    usernameIndex,
                )
                batch.commit().await()
            } catch (e: Exception) {
                runCatching { user.delete().await() }
                throw e
            }

            runCatching { onAuthenticated(uid) }
                .onFailure { err -> Log.w(TAG, "Post-register sync failed for uid=$uid: ${err.message}") }
            Unit
        }.mapFailure()

    override suspend fun login(email: String, password: String): Result<Unit> =
        suspendRunCatching {
            val cleanEmail = email.trim().lowercase(Locale.US)
            val authResult = firebase.auth
                .signInWithEmailAndPassword(cleanEmail, password)
                .await()
            val user = checkNotNull(authResult.user) { "Login succeeded but no user was returned." }
            ensureUserProfileExists(user.uid, user.displayName, user.email ?: cleanEmail)
            runCatching { onAuthenticated(user.uid) }
                .onFailure { err -> Log.w(TAG, "Post-login sync failed for uid=${user.uid}: ${err.message}") }
            Unit
        }.mapFailure()

    override suspend fun logout() {
        if (!firebase.isConfigured) return
        val uid = firebase.auth.currentUser?.uid
        if (uid != null) {
            runCatching { onBeforeSignOut(uid) }
                .onFailure { err -> Log.w(TAG, "Pre-signout token cleanup failed for uid=$uid: ${err.message}") }
        }
        firebase.auth.signOut()
    }

    private suspend fun ensureUserProfileExists(uid: String, displayName: String?, email: String) {
        val docRef = firebase.firestore.collection(FirestorePaths.USERS).document(uid)
        val snapshot = docRef.get().await()
        if (!snapshot.exists()) {
            val fallbackName = (displayName?.takeIf { it.isNotBlank() }
                ?: email.substringBefore("@").ifBlank { "ConnectPayUser" }).take(30)
            val normalizedName = if (fallbackName.length < 3) fallbackName.padEnd(3, '_') else fallbackName
            val usernameLower = normalizedName.lowercase(Locale.US)
            val batch = firebase.firestore.batch()
            batch.set(
                docRef,
                mapOf(
                    "uid" to uid,
                    "username" to normalizedName,
                    "usernameLower" to usernameLower,
                    "email" to email.lowercase(Locale.US),
                    "photoUrl" to null,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.set(
                firebase.firestore.collection(FirestorePaths.PUBLIC_PROFILES).document(uid),
                mapOf(
                    "uid" to uid,
                    "username" to normalizedName,
                    "usernameLower" to usernameLower,
                    "photoUrl" to null,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.set(
                firebase.firestore.collection(FirestorePaths.PUBLIC_USERNAME_INDEX).document(usernameLower),
                mapOf(
                    "uid" to uid,
                    "username" to normalizedName,
                    "photoUrl" to null,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            batch.commit().await()
        } else {
            // Backfill separate publicProfiles/{uid} and publicUsernameIndex/{usernameLower} on login.
            val uname = snapshot.getString("username")?.takeIf { it.length >= 3 } ?: "ConnectPayUser"
            val unameLower = uname.lowercase(Locale.US)
            val photoUrl = snapshot.getString("photoUrl")
            val pubRef = firebase.firestore.collection(FirestorePaths.PUBLIC_PROFILES).document(uid)
            val pubSnap = runCatching { pubRef.get().await() }.getOrNull()
            if (pubSnap == null || !pubSnap.exists()) {
                runCatching {
                    pubRef.set(
                        mapOf(
                            "uid" to uid,
                            "username" to uname,
                            "usernameLower" to unameLower,
                            "photoUrl" to photoUrl,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                }
            }
            val indexRef = firebase.firestore.collection(FirestorePaths.PUBLIC_USERNAME_INDEX).document(unameLower)
            val indexSnap = runCatching { indexRef.get().await() }.getOrNull()
            if (indexSnap == null || !indexSnap.exists()) {
                runCatching {
                    indexRef.set(
                        mapOf(
                            "uid" to uid,
                            "username" to uname,
                            "photoUrl" to photoUrl,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                }
            }
        }
    }

    private fun <T> Result<T>.mapFailure(): Result<T> = recoverCatching { throwable ->
        throw IllegalStateException(friendlyAuthError(throwable), throwable)
    }

    private fun friendlyAuthError(error: Throwable): String = when (error) {
        is FirebaseAuthWeakPasswordException -> "Password is too weak. Use at least 6 characters."
        is FirebaseAuthInvalidCredentialsException -> "Invalid email or password. Please check your credentials."
        is FirebaseAuthUserCollisionException -> "An account with this email already exists."
        is FirebaseAuthInvalidUserException -> "No account found for this email address."
        is FirebaseNetworkException -> "Network error. Check your internet connection and try again."
        else -> error.localizedMessage ?: "Authentication failed. Please try again."
    }

    private companion object {
        const val TAG = "ConnectPayAuth"
    }
}

internal fun DocumentSnapshot.toUserProfile(): UserProfile? {
    if (!exists()) return null
    val username = getString("username") ?: return null
    val email = getString("email") ?: ""
    return UserProfile(
        uid = id,
        username = username,
        email = email,
        photoUrl = getString("photoUrl"),
        createdAtMillis = getTimestamp("createdAt")?.toDate()?.time,
        subscriptionPlan = getString("subscriptionPlan"),
        subscriptionStatus = getString("subscriptionStatus"),
        subscriptionStartedAtMillis = getTimestamp("subscriptionStartedAt")?.toDate()?.time,
        subscriptionExpiresAtMillis = getTimestamp("subscriptionExpiresAt")?.toDate()?.time,
        lastPaymentId = getString("lastPaymentId"),
    )
}
