package com.connectpay.app.feature.home.domain

import android.net.Uri
import com.connectpay.app.feature.authentication.domain.model.UserProfile
import kotlinx.coroutines.flow.Flow

interface UserRepository {
    fun observeRegisteredUsers(excludeUid: String?): Flow<List<UserProfile>>
    fun observeUser(uid: String): Flow<UserProfile?>
    suspend fun getUsersByIds(uids: Set<String>): Map<String, UserProfile>
    suspend fun searchUserByExactIdentifier(query: String, excludeUid: String?): Result<UserProfile?>
    suspend fun updateProfile(uid: String, username: String, photoUrl: String?): Result<Unit>
    suspend fun uploadProfilePhoto(uid: String, imageUri: Uri): Result<String>
    suspend fun syncNotificationPreferences(
        uid: String,
        messageNotificationsEnabled: Boolean,
        groupNotificationsEnabled: Boolean,
        paymentNotificationsEnabled: Boolean,
        requestNotificationsEnabled: Boolean,
        accountNotificationsEnabled: Boolean,
        showMessagePreviewInNotifications: Boolean,
    ): Result<Unit>
}
