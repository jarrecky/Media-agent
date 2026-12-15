package com.jarrecky.mediaagent.domain.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/**
 * Checks the shipped label file against image embeddings that the real SigLIP 2 encoder
 * produced for test images (see tools/siglip_labels), so parsing and the maths match Python.
 */
class ZeroShotTest {
    private val labels = ZeroShotLabels.parse(File("src/main/assets/ai/siglip2_labels.json").readText())
    private val images = Json.parseToJsonElement(
        javaClass.getResource("/siglip2_test_embeddings.json")!!.readText(),
    ).jsonObject.mapValues { (_, v) ->
        val b = ByteBuffer.wrap(Base64.getDecoder().decode(v.jsonPrimitive.content)).order(ByteOrder.LITTLE_ENDIAN)
        FloatArray(768) { b.getFloat() }
    }

    @Test
    fun `label file has all groups`() {
        assertEquals(setOf("content", "quality", "temporary"), labels.groups.keys)
        assertTrue(labels.groups.values.flatten().all { it.embedding.size == 768 })
    }

    @Test
    fun `recognises a chat screenshot and a receipt`() {
        assertEquals("SCREENSHOT", labels.top("content", images.getValue("screenshot_chat.png"), 0.7f))
        assertEquals("DOCUMENT", labels.top("content", images.getValue("receipt.png"), 0.7f))
    }

    @Test
    fun `blur opinion separates a blurred photo from a sharp one`() {
        val blurred = labels.classify("quality", images.getValue("coco_blurred.png")).getValue("BLURRY")
        val sharp = labels.classify("quality", images.getValue("car.jpg")).getValue("BLURRY")
        assertTrue("blurred=$blurred sharp=$sharp", blurred >= 0.95f && sharp < 0.85f)
    }

    @Test
    fun `probabilities in a group sum to one`() {
        assertEquals(1f, labels.classify("content", images.getValue("car.jpg")).values.sum(), 1e-4f)
    }

    @Test
    fun `ordinary photos are not temporary`() {
        val p = labels.classify("temporary", images.getValue("car.jpg")).getValue("TEMPORARY")
        assertTrue("car=$p", p < 0.5f)
    }

    @Test
    fun `int8 cosine`() {
        assertEquals(1f, Vectors.cosine(byteArrayOf(1, 2, 3), byteArrayOf(2, 4, 6)), 1e-6f)
        assertEquals(0f, Vectors.cosine(byteArrayOf(1, 0), byteArrayOf(0, 1)), 1e-6f)
    }
}
