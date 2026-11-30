package com.connectpay.app.feature.notifications.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/**
 * Provides navigation to standard Android application settings when the user chooses
 * to manage notification settings manually. ConnectPay does not request battery
 * optimization exemptions and relies on standard high-priority FCM / OneSignal delivery.
 */
object BatteryOptimizationHelper {

    fun createAppDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
}
