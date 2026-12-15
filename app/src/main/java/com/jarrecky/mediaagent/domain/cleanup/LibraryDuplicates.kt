package com.jarrecky.mediaagent.domain.cleanup

import com.jarrecky.mediaagent.domain.analysis.PerceptualHash
import kotlin.math.abs

/** What duplicate search needs to know about a photo. */
data class HashedPhoto(
    val id: Long,
    val hash: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val sharpness: Double,
    val takenAt: Long,
)

/**
 * Finds copies of the same picture anywhere in the library: the camera original and the copy
 * saved from a messenger (smaller, recompressed), or identical shots. Unlike bursts in events,
 * the copies can be months apart, so the hashes must be nearly identical (≤ [MAX_HAMMING] of
 * 64 bits) and the proportions the same, which rules out crops.
 *
 * Comparing every pair of 50,000 photos would be far too slow, so the 64-bit hash is split into
 * four 16-bit parts: two hashes within 3 bits of each other always share at least one part
 * exactly (pigeonhole), so only photos sharing a part are compared.
 */
object LibraryDuplicates {
    const val MAX_HAMMING = 3
    private const val MAX_ASPECT_DIFFERENCE = 0.02

    fun groups(photos: List<HashedPhoto>): List<List<HashedPhoto>> {
        val parent = IntArray(photos.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        for (band in 0 until 4) {
            val buckets = HashMap<Int, MutableList<Int>>()
            photos.forEachIndexed { i, p -> buckets.getOrPut(((p.hash ushr (band * 16)) and 0xFFFF).toInt()) { mutableListOf() } += i }
            for (members in buckets.values) {
                if (members.size < 2 || members.size > 200) continue // huge buckets are flat images (all-black etc.)
                for (a in members.indices) for (b in a + 1 until members.size) {
                    val x = photos[members[a]]
                    val y = photos[members[b]]
                    if (PerceptualHash.hamming(x.hash, y.hash) <= MAX_HAMMING && sameShape(x, y)) {
                        parent[find(members[a])] = find(members[b])
                    }
                }
            }
        }
        return photos.indices.groupBy(::find).values.filter { it.size > 1 }.map { g -> g.map { photos[it] } }
    }

    /**
     * The copy to keep: the camera original first (copies from messengers are smaller and
     * recompressed), then the higher resolution, the sharper one, and the older one.
     */
    fun best(group: List<HashedPhoto>, isCameraOriginal: (HashedPhoto) -> Boolean): HashedPhoto =
        group.sortedWith(
            compareByDescending<HashedPhoto> { isCameraOriginal(it) }
                .thenByDescending { it.width.toLong() * it.height }
                .thenByDescending { it.sharpness }
                .thenBy { it.takenAt },
        ).first()

    private fun sameShape(a: HashedPhoto, b: HashedPhoto): Boolean {
        if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return true
        val ra = a.width.toDouble() / a.height
        val rb = b.width.toDouble() / b.height
        // A rotated copy (EXIF orientation) has the inverse ratio.
        return abs(ra - rb) / ra <= MAX_ASPECT_DIFFERENCE || abs(ra - 1 / rb) / ra <= MAX_ASPECT_DIFFERENCE
    }
}
