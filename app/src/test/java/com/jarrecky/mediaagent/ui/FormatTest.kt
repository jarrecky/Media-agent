package com.jarrecky.mediaagent.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class FormatTest {
    private fun ms(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun `date ranges`() {
        assertEquals("14–16 Nov 2026", formatDateRange(ms(2026, 11, 14), ms(2026, 11, 16), ZoneOffset.UTC, Locale.UK))
        assertEquals("30 Nov – 2 Dec 2026", formatDateRange(ms(2026, 11, 30), ms(2026, 12, 2), ZoneOffset.UTC, Locale.UK))
        assertEquals("14 Nov 2026", formatDateRange(ms(2026, 11, 14), ms(2026, 11, 14), ZoneOffset.UTC, Locale.UK))
    }

    @Test
    fun `folder names are safe`() {
        assertEquals("Berlin 14–16 Nov 2026", sanitizeFolderName("Berlin/ 14–16 Nov 2026"))
    }

    @Test
    fun `bytes`() {
        assertEquals("1.5 GB", formatBytes(1_610_612_736))
        assertEquals("300 MB", formatBytes(300L * 1024 * 1024))
    }
}
