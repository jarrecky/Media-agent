package com.jarrecky.mediaagent.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LibraryDuplicatesTest {
    private val day = 24 * 60 * 60 * 1000L

    private fun photo(id: Long, hash: Long, w: Int = 4000, h: Int = 3000, at: Long = 0, sharp: Double = 100.0) =
        HashedPhoto(id, hash, w, h, w.toLong() * h / 4, sharp, at)

    @Test
    fun `camera original and its messenger copy months later are one group`() {
        val original = photo(1, 0x1234_5678_9abc_def0, 4000, 3000, at = 0)
        val whatsapp = photo(2, 0x1234_5678_9abc_def0 xor 0b101, 1600, 1200, at = 90 * day) // 2 bits differ
        val other = photo(3, 0x0fed_cba9_8765_4321)
        val groups = LibraryDuplicates.groups(listOf(original, whatsapp, other))
        assertEquals(1, groups.size)
        assertEquals(setOf(1L, 2L), groups[0].map { it.id }.toSet())
        assertEquals(1L, LibraryDuplicates.best(groups[0]) { it.id == 1L }.id)
    }

    @Test
    fun `similar but not identical pictures are not duplicates`() {
        val a = photo(1, 0x1234_5678_9abc_def0)
        val b = photo(2, 0x1234_5678_9abc_def0 xor 0b1111_0000_1111) // 8 bits differ
        assertTrue(LibraryDuplicates.groups(listOf(a, b)).isEmpty())
    }

    @Test
    fun `a crop with other proportions is not a duplicate`() {
        val a = photo(1, 42, 4000, 3000)
        val square = photo(2, 42, 3000, 3000)
        assertTrue(LibraryDuplicates.groups(listOf(a, square)).isEmpty())
    }

    @Test
    fun `a rotated copy still counts`() {
        val a = photo(1, 42, 4000, 3000)
        val rotated = photo(2, 42, 3000, 4000)
        assertEquals(1, LibraryDuplicates.groups(listOf(a, rotated)).size)
    }

    @Test
    fun `without a camera original the bigger and sharper copy is kept`() {
        val small = photo(1, 7, 1600, 1200, sharp = 300.0)
        val big = photo(2, 7, 4000, 3000, sharp = 100.0)
        assertEquals(2L, LibraryDuplicates.best(listOf(small, big)) { false }.id)
    }

    @Test
    fun `finds every pair within the limit in a big random library`() {
        val rnd = Random(1)
        val base = List(2000) { photo(it.toLong(), rnd.nextLong()) }
        // 50 copies, each with up to MAX_HAMMING random bits flipped
        val copies = List(50) { i ->
            var h = base[i].hash
            repeat(LibraryDuplicates.MAX_HAMMING) { h = h xor (1L shl rnd.nextInt(64)) }
            photo(10_000L + i, h)
        }
        val groups = LibraryDuplicates.groups(base + copies)
        assertEquals(50, groups.count { g -> g.any { it.id >= 10_000 } })
    }
}
