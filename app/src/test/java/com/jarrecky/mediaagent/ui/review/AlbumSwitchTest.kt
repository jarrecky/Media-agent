package com.jarrecky.mediaagent.ui.review

import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.domain.compression.VideoAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumSwitchTest {
    private fun media(id: Long, video: Boolean) = MediaEntity(
        id = id, uri = "content://$id", displayName = "$id", mimeType = "", isVideo = video, takenAt = id,
        sizeBytes = 1, width = 1, height = 1, durationMs = 0, latitude = null, longitude = null,
    )

    private val videosOnly = ReviewState(
        loading = false,
        media = listOf(media(1, true), media(2, true)),
        videoActions = mapOf(1L to VideoAction.COMPRESS_MEDIUM, 2L to VideoAction.COMPRESS_MEDIUM),
        createAlbum = true,
    )

    @Test
    fun `deleting every video turns the album off`() {
        val st = videosOnly.copy(videoActions = mapOf(1L to VideoAction.DELETE, 2L to VideoAction.DELETE)).withConsistentAlbum()
        assertFalse(st.createAlbum)
        assertTrue(st.albumAutoOff)
    }

    @Test
    fun `bringing a video back turns it on again`() {
        val off = videosOnly.copy(videoActions = mapOf(1L to VideoAction.DELETE, 2L to VideoAction.DELETE)).withConsistentAlbum()
        val back = off.copy(videoActions = mapOf(1L to VideoAction.KEEP_ORIGINAL, 2L to VideoAction.DELETE)).withConsistentAlbum()
        assertTrue(back.createAlbum)
        assertFalse(back.albumAutoOff)
    }

    @Test
    fun `leaving everything out of the album also turns it off`() {
        assertFalse(videosOnly.copy(excludeFromAlbum = setOf(1, 2)).withConsistentAlbum().createAlbum)
    }

    @Test
    fun `an album the user switched off stays off`() {
        val st = videosOnly.copy(createAlbum = false, albumAutoOff = false).withConsistentAlbum()
        assertFalse(st.createAlbum)
    }
}
