package com.jarrecky.mediaagent.domain.compression

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoCompressionTest {
    @Test
    fun `12 MP photo keeps its resolution on medium`() {
        assertEquals(4000 to 3000, PhotoLevel.MEDIUM.targetSize(4000, 3000))
    }

    @Test
    fun `50 MP photo is scaled to the cap with the same proportions`() {
        val (w, h) = PhotoLevel.MEDIUM.targetSize(8160, 6120)
        assertTrue(w.toLong() * h <= 16_000_000)
        assertEquals(8160.0 / 6120, w.toDouble() / h, 0.01)
    }

    @Test
    fun `a typical 12 MP camera photo is worth compressing, an already small one isn't`() {
        assertTrue(PhotoLevel.worthIt(3_500_000, 4000, 3000, PhotoLevel.MEDIUM)) // ~1.7 MB after
        assertFalse(PhotoLevel.worthIt(1_000_000, 4000, 3000, PhotoLevel.MEDIUM))
    }
}
