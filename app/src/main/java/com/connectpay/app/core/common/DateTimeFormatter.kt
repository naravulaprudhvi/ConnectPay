package com.connectpay.app.core.common

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

object DateTimeFormatter {

    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("MMM d, hh:mm a", Locale.getDefault())
    private val fullDateFormat = SimpleDateFormat("MMM d, yyyy · hh:mm a", Locale.getDefault())

    fun formatMessageTime(millis: Long?): String {
        if (millis == null) return "Sending..."
        return timeFormat.format(Date(millis))
    }

    fun formatRelativeOrShort(millis: Long?): String {
        if (millis == null) return ""
        val diff = System.currentTimeMillis() - millis
        return when {
            diff < TimeUnit.MINUTES.toMillis(1) -> "Just now"
            diff < TimeUnit.HOURS.toMillis(1) -> "${TimeUnit.MILLISECONDS.toMinutes(diff)}m ago"
            diff < TimeUnit.DAYS.toMillis(1) -> timeFormat.format(Date(millis))
            diff < TimeUnit.DAYS.toMillis(7) -> dateTimeFormat.format(Date(millis))
            else -> fullDateFormat.format(Date(millis))
        }
    }

    fun formatFull(millis: Long): String = fullDateFormat.format(Date(millis))

    fun formatExpiryRemaining(expiresAtMillis: Long?, nowMillis: Long = System.currentTimeMillis()): String? {
        if (expiresAtMillis == null) return null
        val remaining = expiresAtMillis - nowMillis
        if (remaining <= 0L) return "Expired"
        val days = TimeUnit.MILLISECONDS.toDays(remaining)
        return when {
            days >= 1L -> "${days}d left"
            else -> {
                val hours = TimeUnit.MILLISECONDS.toHours(remaining).coerceAtLeast(1L)
                "${hours}h left"
            }
        }
    }
}
