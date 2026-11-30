package com.connectpay.app.feature.authentication.domain

import com.connectpay.app.feature.authentication.domain.model.UserProfile
import kotlinx.coroutines.flow.Flow

enum class SessionState { FirebaseNotConfigured, SignedOut, SignedIn }

interface AuthRepository {
    /** False until google-services.json is added to app/. */
    val isFirebaseConfigured: Boolean
    val currentUserId: String?

    fun observeSessionState(): Flow<SessionState>
    fun observeCurrentUserProfile(): Flow<UserProfile?>

    suspend fun register(username: String, email: String, password: String): Result<Unit>
    suspend fun login(email: String, password: String): Result<Unit>
    suspend fun logout()
}
