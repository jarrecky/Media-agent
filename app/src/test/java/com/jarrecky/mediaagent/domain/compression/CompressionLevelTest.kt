package com.jarrecky.mediaagent.domain.compression

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionLevelTest {
    @Test
    fun `portrait 4k medium becomes 720 on the short side`() {
        val t = CompressionLevel.MEDIUM.targetFor(2160, 3840, sourceBitrate = 45_000_000)
        assertEquals(720, t.width)
        assertEquals(1280, t.height)
        assertEquals(2_500_000, t.videoBitrate)
    }

    @Test
    fun `never upscales and never asks for more bitrate than the source`() {
        val t = CompressionLevel.LIGHT.targetFor(1280, 720, sourceBitrate = 4_000_000)
        assertEquals(1280, t.width)
        assertEquals(720, t.height)
        assertEquals(2_800_000, t.videoBitrate)
    }

    @Test
    fun `high compression of a 5 minute 4k clip is a small fraction`() {
        val original = 45_000_000L * 300_000 / 8_000 // ~1.6 GB
        val est = CompressionLevel.HIGH.estimateBytes(300_000, 3840, 2160, 45_000_000)
        assertTrue(est < original / 20)
    }
}
