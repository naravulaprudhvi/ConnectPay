package com.connectpay.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyFormatterTest {

    @Test
    fun `format formats paise minor units in INR`() {
        assertEquals("₹5,000.00", MoneyFormatter.format(500_000L))
        assertEquals("+₹25.50", MoneyFormatter.format(2_550L, includeSign = true))
        assertEquals("-₹0.05", MoneyFormatter.format(-5L))
        assertEquals("₹1,25,000.00", MoneyFormatter.format(12_500_000L))
    }

    @Test
    fun `parseToMinorUnits parses valid decimal strings and rejects invalid ones`() {
        assertEquals(10_000L, MoneyFormatter.parseToMinorUnits("100"))
        assertEquals(1_250L, MoneyFormatter.parseToMinorUnits("12.5"))
        assertEquals(1_234L, MoneyFormatter.parseToMinorUnits("12.34"))
        assertEquals(500_000L, MoneyFormatter.parseToMinorUnits("₹5,000.00"))
        assertNull(MoneyFormatter.parseToMinorUnits(""))
        assertNull(MoneyFormatter.parseToMinorUnits("0"))
        assertNull(MoneyFormatter.parseToMinorUnits("-5"))
        assertNull(MoneyFormatter.parseToMinorUnits("12.345"))
        assertNull(MoneyFormatter.parseToMinorUnits("abc"))
    }
}
