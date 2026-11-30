package com.jarrecky.mediaagent.domain.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Zero-shot labels for SigLIP 2. The text side of each prompt is precomputed by
 * tools/siglip_labels/generate_labels.py, so the phone only needs the image encoder:
 * a label's score is the cosine similarity between the image and its prompt.
 */
class ZeroShotLabels(val logitScale: Float, val groups: Map<String, List<Prompt>>) {

    class Prompt(val kind: String, val embedding: FloatArray)

    /** Probability per kind within [group] (softmax over prompts, summed per kind). */
    fun classify(group: String, image: FloatArray): Map<String, Float> {
        val prompts = groups[group] ?: return emptyMap()
        val img = Vectors.normalized(image)
        val logits = prompts.map { logitScale * Vectors.dot(img, it.embedding) }
        val max = logits.max()
        val e = logits.map { exp((it - max).toDouble()) }
        val sum = e.sum()
        val out = LinkedHashMap<String, Float>()
        prompts.forEachIndexed { i, p -> out[p.kind] = (out[p.kind] ?: 0f) + (e[i] / sum).toFloat() }
        return out
    }

    /** Most likely kind if it reaches [minProbability], else null. */
    fun top(group: String, image: FloatArray, minProbability: Float): String? =
        classify(group, image).maxByOrNull { it.value }?.takeIf { it.value >= minProbability }?.key

    @Serializable
    private class FileFormat(val logitScale: Float, val dimensions: Int, val groups: Map<String, List<Entry>>)

    @Serializable
    private class Entry(val kind: String, val prompt: String, val embedding: String)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): ZeroShotLabels {
            val f = json.decodeFromString(FileFormat.serializer(), text)
            return ZeroShotLabels(
                f.logitScale,
                f.groups.mapValues { (_, entries) ->
                    entries.map { e ->
                        val bytes = ByteBuffer.wrap(Base64.getDecoder().decode(e.embedding)).order(ByteOrder.LITTLE_ENDIAN)
                        Prompt(e.kind, FloatArray(f.dimensions) { bytes.getFloat() })
                    }
                },
            )
        }
    }
}

object Vectors {
    fun dot(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    fun normalized(v: FloatArray): FloatArray {
        val n = sqrt(dot(v, v))
        return if (n == 0f) v else FloatArray(v.size) { v[it] / n }
    }

    /** Average direction of several embeddings (e.g. frames of one video). */
    fun mean(vectors: List<FloatArray>): FloatArray {
        val out = FloatArray(vectors.first().size)
        vectors.forEach { v -> for (i in out.indices) out[i] += Vectors.normalized(v)[i] }
        return normalized(out)
    }

    /** Stores a float vector compactly (little-endian float32) in the database. */
    fun toBytes(v: FloatArray): ByteArray =
        ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putFloat(it) } }.array()

    fun fromBytes(b: ByteArray): FloatArray {
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { buf.getFloat() }
    }

    /** Cosine similarity of two quantized (int8) embeddings, as produced by MediaPipe. */
    fun cosine(a: ByteArray, b: ByteArray): Float {
        var dot = 0L; var na = 0L; var nb = 0L
        for (i in a.indices) {
            dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]
        }
        return if (na == 0L || nb == 0L) 0f else (dot / (sqrt(na.toDouble()) * sqrt(nb.toDouble()))).toFloat()
    }
}
