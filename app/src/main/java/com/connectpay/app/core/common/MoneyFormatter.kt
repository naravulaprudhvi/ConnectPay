package com.connectpay.app.core.common

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Formats and parses simulated monetary amounts stored in paise/minor units (Long, e.g. 500000 = ₹5,000.00).
 * Never uses floating-point arithmetic.
 */
object MoneyFormatter {

    private val indianSymbols = DecimalFormatSymbols(Locale("en", "IN"))

    fun format(amountMinor: Long, currencyCode: String = "INR", includeSign: Boolean = false): String {
        val absMinor = kotlin.math.abs(amountMinor)
        val major = absMinor / 100
        val paise = absMinor % 100
        val integerPart = formatIndianGrouping(major)
        val sign = when {
            amountMinor < 0 -> "-"
            includeSign && amountMinor > 0 -> "+"
            else -> ""
        }
        val symbol = if (currencyCode.equals("INR", ignoreCase = true) || currencyCode.equals("DEMO", ignoreCase = true)) {
            "₹"
        } else {
            "$currencyCode "
        }
        return "$sign$symbol$integerPart.${paise.toString().padStart(2, '0')}"
    }

    fun formatCompact(amountMinor: Long): String = format(amountMinor)

    private fun formatIndianGrouping(value: Long): String {
        val raw = value.toString()
        if (raw.length <= 3) return raw
        val lastThree = raw.takeLast(3)
        val rest = raw.dropLast(3)
        val groupedRest = rest.reversed().chunked(2).joinToString(",").reversed()
        return "$groupedRest,$lastThree"
    }

    /**
     * Parses a user-entered decimal string (up to 2 decimal places) into paise (minor units).
     * Returns null if blank, non-numeric, <= 0, or more than 2 decimal places.
     */
    fun parseToMinorUnits(input: String): Long? {
        val trimmed = input.trim().replace(",", "").replace("₹", "")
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
