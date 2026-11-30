package com.jarrecky.mediaagent.ui.events

import com.jarrecky.mediaagent.work.ScanPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanStatusTest {
    @Test
    fun `pressed but not started is busy`() {
        val s = ScanState(starting = true)
        assertTrue(s.busy)
        assertEquals("Starting scan…", describeScan(s))
    }

    @Test
    fun `analysing shows counts and a determinate bar`() {
        val s = ScanState(running = true, phase = ScanPhase.ANALYZING, done = 120, total = 540)
        assertEquals("Analysing photos and videos · 120 of 540", describeScan(s))
        assertEquals(120f / 540, scanFraction(s)!!, 1e-6f)
    }

    @Test
    fun `unknown amount of work is indeterminate`() {
        assertNull(scanFraction(ScanState(running = true, phase = ScanPhase.NEW_MEDIA, done = 37)))
        assertEquals("Looking for new photos and videos · 37 found", describeScan(ScanState(running = true, phase = ScanPhase.NEW_MEDIA, done = 37)))
    }
}
