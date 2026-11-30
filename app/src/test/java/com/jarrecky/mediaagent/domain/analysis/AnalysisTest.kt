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

    private fun photo(id: Long, at: Long, hash: Long, sharp: Double, emb: ByteArray? = null, eyes: Boolean? = null, blur: Float? = null) =
        PhotoFeatures(id, at, sharp, hash, emb, blur, eyes)

    @Test
    fun `duplicates keep the sharpest of a burst`() {
        val issues = SuggestionEngine.suggest(
            listOf(
                photo(1, 0, hash = 0b1111, sharp = 100.0),
                photo(2, 2_000, hash = 0b1110, sharp = 300.0),
                photo(3, 4_000, hash = 0b1111, sharp = 90.0),
                photo(4, 10 * 60_000, hash = 0b1111, sharp = 80.0), // same look, much later
                photo(5, 5_000, hash = -1L, sharp = 95.0), // different picture
            ),
        )
        assertEquals(PhotoIssue.DUPLICATE, issues[1])
        assertEquals(PhotoIssue.DUPLICATE, issues[3])
        assertEquals(null, issues[2])
        assertEquals(null, issues[4])
        assertEquals(null, issues[5])
    }

    @Test
    fun `embeddings catch duplicates the pixel hash misses`() {
        val a = byteArrayOf(10, 20, 30, 40)
        val nearlyA = byteArrayOf(11, 20, 29, 41)
        val issues = SuggestionEngine.suggest(
            listOf(photo(1, 0, hash = 0, sharp = 200.0, emb = a), photo(2, 3_000, hash = -1L, sharp = 150.0, emb = nearlyA)),
        )
        assertEquals(PhotoIssue.DUPLICATE, issues[2])
    }

    @Test
    fun `closed eyes are flagged only when a good shot of the same moment exists`() {
        val scene = byteArrayOf(10, 20, 30, 40)
        val other = byteArrayOf(-40, 30, -20, 10)
        val withAlternative = SuggestionEngine.suggest(
            listOf(
                photo(1, 0, hash = 0, sharp = 200.0, emb = scene, eyes = true),
                photo(2, 5 * 60_000, hash = -1L, sharp = 200.0, emb = byteArrayOf(10, 22, 29, 38), eyes = false),
            ),
        )
        assertEquals(PhotoIssue.EYES_CLOSED, withAlternative[1])
        val alone = SuggestionEngine.suggest(
            listOf(photo(1, 0, hash = 0, sharp = 200.0, emb = scene, eyes = true), photo(2, 5 * 60_000, hash = -1L, sharp = 200.0, emb = other, eyes = false)),
        )
        assertEquals(null, alone[1])
    }

    @Test
    fun `AI overrules a low sharpness score on a clean photo and confirms real blur`() {
        val median = 400.0
        assertTrue(SuggestionEngine.isBlurry(photo(1, 0, 0, sharp = 20.0), median)) // no AI: Laplacian decides
        assertFalse(SuggestionEngine.isBlurry(photo(1, 0, 0, sharp = 20.0, blur = 0.6f), median)) // e.g. clear sky
        assertTrue(SuggestionEngine.isBlurry(photo(1, 0, 0, sharp = 20.0, blur = 0.97f), median))
        assertTrue(SuggestionEngine.isBlurry(photo(1, 0, 0, sharp = 300.0, blur = 0.97f), median)) // AI sure + below median
    }
}
