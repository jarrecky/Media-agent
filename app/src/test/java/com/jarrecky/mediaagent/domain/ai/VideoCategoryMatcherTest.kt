package com.jarrecky.mediaagent.domain.ai

import com.jarrecky.mediaagent.domain.ai.VideoCategoryMatcher.Category
import com.jarrecky.mediaagent.domain.compression.VideoAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class VideoCategoryMatcherTest {
    private val rnd = Random(7)
    private fun scene() = FloatArray(64) { rnd.nextFloat() * 2 - 1 }
    private fun like(scene: FloatArray, noise: Float = 0.35f) =
        Vectors.normalized(FloatArray(scene.size) { scene[it] + (rnd.nextFloat() * 2 - 1) * noise })

    private val studio = scene()
    private val stage = scene()
    private val classes = Category(1, "Dance classes", VideoAction.COMPRESS_HIGH, List(3) { like(studio) })
    private val showcases = Category(2, "Showcases", VideoAction.KEEP_ORIGINAL, List(2) { like(stage) })

    @Test
    fun `video goes to the category whose examples it looks like`() {
        assertEquals("Dance classes", VideoCategoryMatcher.match(like(studio), listOf(classes, showcases))?.category?.name)
        assertEquals("Showcases", VideoCategoryMatcher.match(like(stage), listOf(classes, showcases))?.category?.name)
    }

    @Test
    fun `unrelated video matches nothing`() {
        assertNull(VideoCategoryMatcher.match(like(scene()), listOf(classes, showcases)))
    }

    @Test
    fun `ambiguous between levels gives no match`() {
        val mixed = Vectors.normalized(FloatArray(64) { studio[it] + stage[it] })
        val classesLikeMixed = classes.copy(examples = listOf(mixed))
        val showcasesLikeMixed = showcases.copy(examples = listOf(mixed))
        assertNull(VideoCategoryMatcher.match(mixed, listOf(classesLikeMixed, showcasesLikeMixed)))
    }

    @Test
    fun `categories without examples are ignored`() {
        assertNull(VideoCategoryMatcher.match(like(studio), listOf(classes.copy(examples = emptyList()))))
    }
}
