package com.jarrecky.mediaagent.platform

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class VideoDateTest {
    private val takenAt = LocalDateTime.of(2026, 11, 15, 16, 45, 56).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun `mp4 date that matches the original passes`() {
        assertTrue(VideoCompressor.sameMoment("20261115T164556.000Z", takenAt))
        assertTrue(VideoCompressor.sameMoment("20261115T164557.000Z", takenAt + 400)) // whole seconds
    }

    @Test
    fun `missing or wrong date fails`() {
        assertFalse(VideoCompressor.sameMoment(null, takenAt))
        assertFalse(VideoCompressor.sameMoment("19040101T000000.000Z", takenAt)) // MP4 "no date"
        assertFalse(VideoCompressor.sameMoment("20261203T090000.000Z", takenAt)) // day of compression
    }
}
