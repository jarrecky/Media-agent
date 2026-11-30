package com.jarrecky.mediaagent.domain.analysis

import com.jarrecky.mediaagent.domain.ai.Vectors

/** Everything known about one photo of an event; AI fields are null when the models are not available. */
data class PhotoFeatures(
    val id: Long,
    val takenAt: Long,
    val sharpness: Double,
    val hash: Long,
    val embedding: ByteArray? = null,
    val aiBlurry: Float? = null,
    val eyesClosed: Boolean? = null,
)

enum class PhotoIssue { BLURRY, DUPLICATE, EYES_CLOSED }

/**
 * Decides which photos to suggest for removal. Without AI it uses the sharpness score and
 * perceptual hashes; with AI it also recognises near-duplicates that differ more than pixels
 * do (a slightly moved camera), asks SigLIP for a second opinion on blur, and flags closed
 * eyes only when a similar shot with open eyes exists.
 */
object SuggestionEngine {
    const val DUPLICATE_SIMILARITY = 0.93f
    const val SAME_MOMENT_SIMILARITY = 0.80f
    private const val DUPLICATE_WINDOW_MS = 60_000L
    private const val SAME_MOMENT_WINDOW_MS = 10 * 60_000L

    fun suggest(photos: List<PhotoFeatures>): Map<Long, PhotoIssue> {
        if (photos.isEmpty()) return emptyMap()
        val sorted = photos.sortedBy { it.takenAt }
        val result = HashMap<Long, PhotoIssue>()

        // 1. Duplicates: same burst, keep the best shot.
        for (group in duplicateGroups(sorted)) {
            val keep = group.maxBy(::quality)
            group.filter { it.id != keep.id }.forEach { result[it.id] = PhotoIssue.DUPLICATE }
        }

        // 2. Closed eyes, only if the same moment has a shot with open eyes.
        for (p in sorted) {
            if (p.id in result || p.eyesClosed != true || p.embedding == null) continue
            val better = sorted.any { o ->
                o.id != p.id && o.eyesClosed == false && o.embedding != null &&
                    kotlin.math.abs(o.takenAt - p.takenAt) <= SAME_MOMENT_WINDOW_MS &&
                    Vectors.cosine(p.embedding, o.embedding) >= SAME_MOMENT_SIMILARITY
            }
            if (better) result[p.id] = PhotoIssue.EYES_CLOSED
        }

        // 3. Blur: the Laplacian score, confirmed (or overruled) by SigLIP when available.
        val median = sorted.map { it.sharpness }.sorted()[sorted.size / 2]
        for (p in sorted) {
            if (p.id in result) continue
            if (isBlurry(p, median)) result[p.id] = PhotoIssue.BLURRY
        }
        return result
    }

    fun isBlurry(p: PhotoFeatures, eventMedian: Double): Boolean {
        val laplacian = BlurDetector.isBlurry(p.sharpness, eventMedian)
        val ai = p.aiBlurry ?: return laplacian
        // Calibrated on test images: blurred photos score ~0.96, sharp ones 0.5-0.8.
        return (laplacian && ai >= 0.85f) || (ai >= 0.95f && p.sharpness < eventMedian)
    }

    private fun quality(p: PhotoFeatures): Double {
        var q = p.sharpness
        if (p.eyesClosed == true) q *= 0.3
        p.aiBlurry?.let { q *= (1.2 - it) }
        return q
    }

    private fun duplicateGroups(sorted: List<PhotoFeatures>): List<List<PhotoFeatures>> {
        val parent = IntArray(sorted.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        for (i in sorted.indices) {
            var j = i + 1
            while (j < sorted.size && sorted[j].takenAt - sorted[i].takenAt <= DUPLICATE_WINDOW_MS) {
                val a = sorted[i]; val b = sorted[j]
                val similar = PerceptualHash.hamming(a.hash, b.hash) <= 8 ||
                    (a.embedding != null && b.embedding != null && Vectors.cosine(a.embedding, b.embedding) >= DUPLICATE_SIMILARITY)
                if (similar) parent[find(j)] = find(i)
                j++
            }
        }
        return sorted.indices.groupBy(::find).values.filter { it.size > 1 }.map { g -> g.map { sorted[it] } }
    }
}
