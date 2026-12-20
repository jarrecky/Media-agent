package com.jarrecky.mediaagent.domain.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BackupDeltaTest {
    private val original = Random(1).nextBytes(200_000)

    private fun stripped(): ByteArray = original.copyOf(120_000).also {
        // A flag flipped in the kept part, like MotionPhoto="1" -> "0".
        it[500] = (it[500] + 1).toByte()
        it[9_000] = (it[9_000] + 1).toByte()
    }

    @Test fun restoresOriginalFromCutAndFlippedBytes() {
        val result = stripped()
        val delta = BackupDelta.encode(original, result)!!
        // Holds about the cut-off tail, not a whole copy.
        assertTrue(delta.size < 80_000 + 200)
        assertEquals(BackupDelta.Header(200_000, 120_000), BackupDelta.header(delta))
        assertArrayEquals(original, BackupDelta.restore(result, delta))
    }

    @Test fun refusesFileChangedSinceTheEdit() {
        val result = stripped()
        val delta = BackupDelta.encode(original, result)!!
        val changed = result.copyOf().also { it[10] = (it[10] + 1).toByte() }
        assertNull(BackupDelta.restore(changed, delta))
        assertNull(BackupDelta.restore(result.copyOf(119_999), delta))
    }

    @Test fun needsFullBackupWhenMuchChanged() {
        val recompressed = Random(2).nextBytes(150_000)
        assertNull(BackupDelta.encode(original, recompressed))
        assertNull(BackupDelta.encode(original.copyOf(100), original))
    }

    @Test fun noChangesAtAllIsJustTheTail() {
        val result = original.copyOf(150_000)
        val delta = BackupDelta.encode(original, result)
        assertNotNull(delta)
        assertArrayEquals(original, BackupDelta.restore(result, delta!!))
    }
}
