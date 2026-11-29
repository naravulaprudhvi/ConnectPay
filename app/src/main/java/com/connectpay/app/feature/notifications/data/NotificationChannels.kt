package com.connectpay.app.feature.notifications.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {
    const val MESSAGES = "messages"
    const val PAYMENTS = "payments"

    fun create(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(MESSAGES, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "New chat messages"
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(PAYMENTS, "Payments", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Money sent, received or failed"
            },
        )
    }
}
