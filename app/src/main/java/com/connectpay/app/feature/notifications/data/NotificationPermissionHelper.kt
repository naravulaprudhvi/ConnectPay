package com.connectpay.app.feature.notifications.data

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Manages Android 13+ `POST_NOTIFICATIONS` permission checks and rationale state
 * without repeatedly prompting users after denial or requesting battery exemptions.
 */
object NotificationPermissionHelper {

    private const val PREFS_NAME = "connectpay_notification_permission"
    private const val KEY_REQUESTED = "post_notifications_requested"
    private const val KEY_DISMISSED = "post_notifications_banner_dismissed"

    fun isRuntimePermissionRequired(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun hasNotificationPermission(context: Context): Boolean =
        !isRuntimePermissionRequired() ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun areNotificationsBlockedByOs(context: Context): Boolean =
        !hasNotificationPermission(context) ||
            !NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun hasRequestedPermission(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_REQUESTED, false)

    fun markPermissionRequested(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_REQUESTED, true)
            .apply()
    }

    fun isRationaleBannerDismissed(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DISMISSED, false)

    fun dismissRationaleBanner(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DISMISSED, true)
            .apply()
    }

    fun shouldShowOneTimePrePrompt(context: Context): Boolean {
        if (!isRuntimePermissionRequired()) return false
        if (hasNotificationPermission(context)) return false
        return !hasRequestedPermission(context)
    }

    /**
     * Returns true only when Android still allows showing the runtime permission dialog
     * (never asked before, or user has not permanently denied).
     */
    fun canRequestRuntimePermission(context: Context): Boolean {
        if (!isRuntimePermissionRequired() || hasNotificationPermission(context)) return false
        if (!hasRequestedPermission(context)) return true
        val activity = context.findActivity() ?: return false
        return ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
