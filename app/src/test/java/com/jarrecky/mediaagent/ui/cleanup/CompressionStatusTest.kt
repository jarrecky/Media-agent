package com.jarrecky.mediaagent.ui.cleanup

import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionStatusTest {
    private val task = CompressionTaskEntity(
        mediaId = 7, eventId = 1, sourceUri = "content://x", displayName = "class.mp4",
        level = "MEDIUM", status = TaskStatus.QUEUED, originalBytes = 300L * 1024 * 1024,
    )
    private val unplugged = PowerState(charging = false, batteryPercent = 60)
    private val charging = PowerState(charging = true, batteryPercent = 60)

    @Test
    fun `not charging waits for charger`() {
        assertTrue(describeTask(task, unplugged, CompressionWork(), onlyWhenIdle = true).startsWith("Waiting for charger"))
    }

    @Test
    fun `charging explains the remaining condition`() {
        assertTrue(waitingReason(charging, onlyWhenIdle = true).contains("idle"))
        assertTrue(waitingReason(charging, onlyWhenIdle = false).contains("starting shortly"))
        assertTrue(waitingReason(PowerState(true, 10), onlyWhenIdle = false).contains("battery"))
    }

    @Test
    fun `running video shows percent, others are next in line`() {
        val work = CompressionWork(running = true, mediaId = 7, percent = 42)
        assertEquals("Compressing… 42% · medium", describeTask(task, charging, work, onlyWhenIdle = true))
        assertTrue(describeTask(task.copy(mediaId = 8), charging, work, onlyWhenIdle = true).startsWith("Next in line"))
    }
}
