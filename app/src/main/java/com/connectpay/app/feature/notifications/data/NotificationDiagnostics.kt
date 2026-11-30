package com.connectpay.app.feature.notifications.data

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.connectpay.app.BuildConfig

data class ChannelDiagnostic(
    val id: String,
    val name: String,
    val importance: Int,
    val isHeadsUpCapable: Boolean,
    val soundEnabled: Boolean,
    val vibrationEnabled: Boolean,
)

data class NotificationDiagnosticReport(
    val runtimePermissionGranted: Boolean,
    val appNotificationsEnabled: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val dndModeName: String,
    val dndBlocksNotifications: Boolean,
    val fcmTokenPrefix: String?,
    val fcmLastSyncMillis: Long?,
    val oneSignalConfigured: Boolean,
    val oneSignalOptedIn: Boolean,
    val oneSignalSubscriptionPrefix: String?,
    val chatBackendStatus: String,
    val chatBackendConfigured: Boolean,
    val channels: List<ChannelDiagnostic>,
)

object NotificationDiagnostics {

    fun inspect(
        context: Context,
        tokenManager: FcmTokenManager,
        oneSignalManager: OneSignalManager? = null,
    ): NotificationDiagnosticReport {
        NotificationChannels.create(context)
        val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

        val appEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        val batteryIgnored = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
        val sysManager = context.getSystemService(NotificationManager::class.java)

        val (dndName, dndBlocks) = when (sysManager?.currentInterruptionFilter) {
            NotificationManager.INTERRUPTION_FILTER_NONE -> "Total Silence" to true
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "Alarms Only" to true
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "Priority Only (DND)" to false
            else -> "Normal (All allowed)" to false
        }

        val channelList = NotificationChannels.allChannelIds.mapNotNull { id ->
            val ch = sysManager?.getNotificationChannel(id) ?: return@mapNotNull null
            ChannelDiagnostic(
                id = ch.id,
                name = ch.name?.toString() ?: ch.id,
                importance = ch.importance,
                isHeadsUpCapable = ch.importance >= NotificationManager.IMPORTANCE_HIGH,
                soundEnabled = ch.sound != null,
                vibrationEnabled = ch.shouldVibrate(),
            )
        }

        val (prefix, lastSync) = tokenManager.getLastSyncInfo()
        val oneSignalStatus = oneSignalManager?.status?.value
        val rawBackendUrl = BuildConfig.NOTIFICATION_BACKEND_URL.trim()
        val (backendConfigured, backendStatus) = when {
            rawBackendUrl.isBlank() -> false to "Not configured (set NOTIFICATION_BACKEND_URL)"
            rawBackendUrl.startsWith("https://", ignoreCase = true) -> true to rawBackendUrl
            BuildConfig.DEBUG && rawBackendUrl.startsWith("http://", ignoreCase = true) -> true to "$rawBackendUrl (debug)"
            else -> false to "Blocked cleartext HTTP in release build"
        }
        return NotificationDiagnosticReport(
            runtimePermissionGranted = runtimeGranted,
            appNotificationsEnabled = appEnabled,
            batteryOptimizationIgnored = batteryIgnored,
            dndModeName = dndName,
            dndBlocksNotifications = dndBlocks,
            fcmTokenPrefix = prefix,
            fcmLastSyncMillis = lastSync,
            oneSignalConfigured = oneSignalStatus?.isConfigured == true,
            oneSignalOptedIn = oneSignalStatus?.isPushOptedIn == true,
            oneSignalSubscriptionPrefix = oneSignalStatus?.subscriptionIdPrefix,
            chatBackendStatus = backendStatus,
            chatBackendConfigured = backendConfigured,
            channels = channelList,
        )
    }

    fun importanceLabel(importance: Int): String = when (importance) {
        NotificationManager.IMPORTANCE_NONE -> "Blocked"
        NotificationManager.IMPORTANCE_MIN -> "Min (No sound/popup)"
        NotificationManager.IMPORTANCE_LOW -> "Low (Silent)"
        NotificationManager.IMPORTANCE_DEFAULT -> "Default (No heads-up)"
        NotificationManager.IMPORTANCE_HIGH -> "High (Heads-up enabled)"
        else -> "Unknown ($importance)"
    }
}
