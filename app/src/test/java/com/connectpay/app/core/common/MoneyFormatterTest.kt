package com.connectpay.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyFormatterTest {

    @Test
    fun `format formats positive minor units`() {
        assertEquals("1,000.00 DEMO", MoneyFormatter.format(100_000L))
        assertEquals("+25.50 DEMO", MoneyFormatter.format(2_550L, includeSign = true))
        assertEquals("-0.05 DEMO", MoneyFormatter.format(-5L))
    }

    @Test
    fun `parseToMinorUnits parses valid decimal strings and rejects invalid ones`() {
        assertEquals(10_000L, MoneyFormatter.parseToMinorUnits("100"))
        assertEquals(1_250L, MoneyFormatter.parseToMinorUnits("12.5"))
        assertEquals(1_234L, MoneyFormatter.parseToMinorUnits("12.34"))
        assertEquals(1_000_00L, MoneyFormatter.parseToMinorUnits("1,000.00"))
        assertNull(MoneyFormatter.parseToMinorUnits(""))
        assertNull(MoneyFormatter.parseToMinorUnits("0"))
        assertNull(MoneyFormatter.parseToMinorUnits("-5"))
        assertNull(MoneyFormatter.parseToMinorUnits("12.345"))
        assertNull(MoneyFormatter.parseToMinorUnits("abc"))
    }
}
