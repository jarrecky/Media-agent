package com.jarrecky.mediaagent.domain.ai

import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.domain.compression.VideoAction.COMPRESS_HIGH
import com.jarrecky.mediaagent.domain.compression.VideoAction.COMPRESS_LIGHT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class VideoActionLearnerTest {
    private val rnd = Random(42)
    private fun scene() = FloatArray(64) { rnd.nextFloat() * 2 - 1 }

    /** A different video of the same kind of scene (cosine ~0.9 to the scene). */
    private fun like(scene: FloatArray) = Vectors.normalized(FloatArray(scene.size) { scene[it] + (rnd.nextFloat() * 2 - 1) * 0.35f })

    private val studio = scene()
    private val stage = scene()

    private fun ex(base: FloatArray, action: VideoAction) = VideoActionLearner.Example(like(base), action)

    @Test
    fun `suggests what the user picked for similar videos`() {
        val history = List(4) { ex(studio, COMPRESS_HIGH) } + List(3) { ex(stage, COMPRESS_LIGHT) }
        assertEquals(COMPRESS_HIGH, VideoActionLearner.suggest(like(studio), history)?.action)
        assertEquals(COMPRESS_LIGHT, VideoActionLearner.suggest(like(stage), history)?.action)
    }

    @Test
    fun `no suggestion without enough similar history`() {
        assertNull(VideoActionLearner.suggest(like(studio), listOf(ex(studio, COMPRESS_HIGH))))
        assertNull(VideoActionLearner.suggest(like(studio), List(5) { ex(stage, COMPRESS_LIGHT) }))
    }

    @Test
    fun `no suggestion when the user was inconsistent`() {
        val history = List(3) { ex(studio, COMPRESS_HIGH) } + List(3) { ex(studio, COMPRESS_LIGHT) }
        assertNull(VideoActionLearner.suggest(like(studio), history))
    }

    @Test
    fun `never proposes deleting`() {
        assertNull(VideoActionLearner.suggest(like(studio), List(5) { ex(studio, VideoAction.DELETE) }))
    }

    @Test
    fun `fingerprints survive the database round trip`() {
        val v = like(studio)
        assertEquals(v.toList(), Vectors.fromBytes(Vectors.toBytes(v)).toList())
    }
}
