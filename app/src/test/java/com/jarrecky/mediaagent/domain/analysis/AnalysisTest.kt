package com.jarrecky.mediaagent.domain.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AnalysisTest {
    private val w = 64
    private val h = 64

    private fun checkerboard(cell: Int) = IntArray(w * h) { i -> if ((i % w / cell + i / w / cell) % 2 == 0) 230 else 20 }

    /** 5x5 box blur, a stand-in for an out-of-focus shot. */
    private fun blur(src: IntArray, r: Int = 3): IntArray = IntArray(src.size) { i ->
        val x = i % w; val y = i / w
        var sum = 0; var n = 0
        for (dy in -r..r) for (dx in -r..r) {
            val xx = x + dx; val yy = y + dy
            if (xx in 0 until w && yy in 0 until h) { sum += src[yy * w + xx]; n++ }
        }
        sum / n
    }

    @Test
    fun `sharp image scores much higher than blurred copy`() {
        val sharp = checkerboard(4)
        val s = BlurDetector.laplacianVariance(sharp, w, h)
        val b = BlurDetector.laplacianVariance(blur(sharp), w, h)
        assertTrue("sharp=$s blurred=$b", s > 10 * b)
    }

    @Test
    fun `blurry threshold is relative to the event`() {
        assertTrue(BlurDetector.isBlurry(score = 20.0, eventMedian = 400.0))
        assertFalse(BlurDetector.isBlurry(score = 300.0, eventMedian = 400.0))
        assertTrue(BlurDetector.isBlurry(score = 5.0, eventMedian = 10.0)) // flat regardless
    }

    @Test
    fun `near-identical images have close hashes, different ones do not`() {
        val a = checkerboard(8)
        val rnd = Random(1)
        val noisy = IntArray(a.size) { (a[it] + rnd.nextInt(-10, 10)).coerceIn(0, 255) }
        val other = IntArray(w * h) { i -> (i % w) * 4 } // horizontal gradient
        val ha = PerceptualHash.dHash(a, w, h)
        assertTrue(PerceptualHash.hamming(ha, PerceptualHash.dHash(noisy, w, h)) <= 8)
        assertTrue(PerceptualHash.hamming(ha, PerceptualHash.dHash(other, w, h)) > 8)
    }

    @Test
    fun `duplicates keep the sharpest of a burst`() {
        val groups = DuplicateFinder.findGroups(
            listOf(
                AnalyzedPhoto(1, 0, hash = 0b1111, sharpness = 100.0),
                AnalyzedPhoto(2, 2_000, hash = 0b1110, sharpness = 300.0),
                AnalyzedPhoto(3, 4_000, hash = 0b1111, sharpness = 50.0),
                AnalyzedPhoto(4, 10 * 60_000, hash = 0b1111, sharpness = 80.0), // same look, much later
                AnalyzedPhoto(5, 5_000, hash = -1L, sharpness = 90.0), // different picture
            ),
        )
        assertEquals(1, groups.size)
        assertEquals(2L, groups[0].keep)
        assertEquals(setOf(1L, 3L), groups[0].duplicates.toSet())
    }
}
