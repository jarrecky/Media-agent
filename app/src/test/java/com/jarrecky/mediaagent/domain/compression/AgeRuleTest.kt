package com.jarrecky.mediaagent.domain.compression

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class AgeRuleTest {
    private val utc = ZoneOffset.UTC
    private fun ms(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(utc).toInstant().toEpochMilli()
    private val now = ms(2026, 11, 30)
    private val rule = AgeRule(months = 15, action = VideoAction.COMPRESS_MEDIUM)

    @Test
    fun `15 months is counted in calendar months`() {
        assertEquals(ms(2025, 8, 30), rule.cutoff(now, utc))
    }

    @Test
    fun `old video without category gets the rule level`() {
        assertEquals(VideoAction.COMPRESS_MEDIUM, rule.decide(ms(2025, 1, 10), now, utc, categoryAction = null))
    }

    @Test
    fun `recent video is left to the usual defaults`() {
        assertNull(rule.decide(ms(2026, 6, 1), now, utc, categoryAction = null))
    }

    @Test
    fun `a matching category always wins, even keep original`() {
        assertEquals(VideoAction.KEEP_ORIGINAL, rule.decide(ms(2024, 1, 1), now, utc, VideoAction.KEEP_ORIGINAL))
        assertEquals(VideoAction.COMPRESS_HIGH, rule.decide(ms(2026, 6, 1), now, utc, VideoAction.COMPRESS_HIGH))
    }
}
