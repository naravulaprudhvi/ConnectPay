package com.connectpay.app.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.TimeUnit

class DateTimeFormatterTest {

    @Test
    fun `formatExpiryRemaining reports days, hours, or expired`() {
        val now = 1_700_000_000_000L
        assertNull(DateTimeFormatter.formatExpiryRemaining(null, now))
        assertEquals("Expired", DateTimeFormatter.formatExpiryRemaining(now - 1, now))
        assertEquals("15d left", DateTimeFormatter.formatExpiryRemaining(now + TimeUnit.DAYS.toMillis(15), now))
        assertEquals("5h left", DateTimeFormatter.formatExpiryRemaining(now + TimeUnit.HOURS.toMillis(5), now))
    }
}
