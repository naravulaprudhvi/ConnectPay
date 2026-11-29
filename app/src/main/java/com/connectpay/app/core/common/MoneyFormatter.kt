package com.connectpay.app.core.common

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * Formats and parses simulated monetary amounts stored in minor units (Long, e.g. 1000 = 10.00).
 * Never uses floating-point arithmetic.
 */
object MoneyFormatter {

    fun format(amountMinor: Long, currencyCode: String = "DEMO", includeSign: Boolean = false): String {
        val absMinor = kotlin.math.abs(amountMinor)
        val major = absMinor / 100
        val cents = absMinor % 100
        val integerPart = NumberFormat.getIntegerInstance(Locale.US).format(major)
        val sign = when {
            amountMinor < 0 -> "-"
            includeSign && amountMinor > 0 -> "+"
            else -> ""
        }
        return "$sign$integerPart.${cents.toString().padStart(2, '0')} $currencyCode"
    }

    fun formatCompact(amountMinor: Long): String {
        val absMinor = kotlin.math.abs(amountMinor)
        val major = absMinor / 100
        val cents = absMinor % 100
        val integerPart = NumberFormat.getIntegerInstance(Locale.US).format(major)
        val prefix = if (amountMinor < 0) "-$" else "$"
        return "$prefix$integerPart.${cents.toString().padStart(2, '0')}"
    }

    /**
     * Parses a user-entered decimal string (up to 2 decimal places) into minor units.
     * Returns null if blank, non-numeric, <= 0, or more than 2 decimal places.
     */
    fun parseToMinorUnits(input: String): Long? {
        val trimmed = input.trim().replace(",", "")
        if (trimmed.isEmpty()) return null
        return try {
            val bd = BigDecimal(trimmed)
            if (bd <= BigDecimal.ZERO) return null
            if (bd.scale() > 2) return null
            val minor = bd.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY)
            minor.longValueExact()
        } catch (_: Exception) {
            null
        }
    }
}
