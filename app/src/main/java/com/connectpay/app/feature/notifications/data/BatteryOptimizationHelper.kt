package com.connectpay.app.feature.notifications.data

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/**
 * Checks and requests Android battery optimization exemption so background FCM
 * high-priority data payloads can wake [ConnectPayMessagingService] reliably.
 */
object BatteryOptimizationHelper {

    private const val TAG = "ConnectPayBattery"

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }
            .getOrDefault(false)
    }

    @SuppressLint("BatteryLife")
    fun createRequestExemptionIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    fun createBatterySettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    fun createAppDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

    /**
     * Prompts the user to exclude ConnectPay from battery optimization, falling back to
     * system battery settings if the direct exemption dialog is unsupported on the device.
     */
    fun requestExemption(context: Context): Boolean {
        val candidates = listOf(
            createRequestExemptionIntent(context),
            createBatterySettingsIntent(context),
            createAppDetailsIntent(context),
        )
        for (intent in candidates) {
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        Log.w(TAG, "No system activity available to configure battery optimization")
        return false
    }
}
