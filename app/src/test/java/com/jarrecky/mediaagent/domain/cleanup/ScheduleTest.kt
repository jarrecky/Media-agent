package com.jarrecky.mediaagent.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset

class ScheduleTest {
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    @Test
    fun `off never runs, daily and weekly run when their time came`() {
        assertFalse(CleanupSchedule(ScheduleFrequency.OFF).isDue(0, 30 * day))
        assertTrue(CleanupSchedule(ScheduleFrequency.DAILY).isDue(0, day - 2 * hour)) // woke up a bit early
        assertFalse(CleanupSchedule(ScheduleFrequency.WEEKLY).isDue(0, 3 * day))
        assertTrue(CleanupSchedule(ScheduleFrequency.WEEKLY).isDue(0, 7 * day))
    }

    @Test
    fun `next run is the coming 3 am`() {
        val zone = ZoneOffset.UTC
        val evening = LocalDateTime.of(2026, 12, 15, 22, 30).toInstant(zone).toEpochMilli()
        assertEquals(Duration.ofMinutes(4 * 60 + 30), CleanupSchedule(hour = 3).delayUntilNextRun(evening, zone))
        val early = LocalDateTime.of(2026, 12, 15, 1, 0).toInstant(zone).toEpochMilli()
        assertEquals(Duration.ofHours(2), CleanupSchedule(hour = 3).delayUntilNextRun(early, zone))
    }
}
