package com.jarrecky.mediaagent.data.log

import com.jarrecky.mediaagent.data.db.ActionLogEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionLogTest {
    private val day = 24 * 60 * 60 * 1000L

    private fun entry(kind: ActionKind, at: Long = 0, payload: ActionPayload = ActionPayload(), undoneAt: Long? = null) =
        ActionLogEntity(1, at, kind.name, "t", 1, ActionLog.json.encodeToString(ActionPayload.serializer(), payload), undoneAt)

    @Test
    fun `trash can be undone for 30 days`() {
        assertTrue(ActionLog.canUndo(entry(ActionKind.TRASHED), now = 29 * day))
        assertFalse(ActionLog.canUndo(entry(ActionKind.TRASHED), now = 31 * day))
    }

    @Test
    fun `moves and ignored places have no time limit`() {
        assertTrue(ActionLog.canUndo(entry(ActionKind.MOVED_TO_ALBUM), now = 400 * day))
        assertTrue(ActionLog.canUndo(entry(ActionKind.PLACE_IGNORED), now = 400 * day))
    }

    @Test
    fun `undone entries can't be undone again`() {
        assertFalse(ActionLog.canUndo(entry(ActionKind.TRASHED, undoneAt = 5), now = 10))
    }

    @Test
    fun `payload survives the database`() {
        val p = ActionPayload(uris = listOf("content://a"), moves = listOf(Move("content://b", "DCIM/Camera/")), copies = listOf("content://c"), taskIds = listOf(7))
        assertEquals(p, ActionLog.payloadOf(entry(ActionKind.ORIGINALS_TRASHED_AFTER_COMPRESSION, payload = p)))
    }
}
