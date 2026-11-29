package com.jarrecky.mediaagent.domain.analysis

data class AnalyzedPhoto(
    val id: Long,
    val takenAt: Long,
    val hash: Long,
    val sharpness: Double,
)

/**
 * Groups near-identical photos taken shortly after one another and picks the sharpest one
 * of each group as the keeper. Everything else in a group is suggested for removal.
 */
object DuplicateFinder {

    data class Group(val keep: Long, val duplicates: List<Long>)

    fun findGroups(
        photos: List<AnalyzedPhoto>,
        maxTimeGapMs: Long = 60_000,
        maxHamming: Int = 8,
    ): List<Group> {
        val sorted = photos.sortedBy { it.takenAt }
        val parent = IntArray(sorted.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }
            return x
        }
        for (i in sorted.indices) {
            var j = i + 1
            while (j < sorted.size && sorted[j].takenAt - sorted[i].takenAt <= maxTimeGapMs) {
                if (PerceptualHash.hamming(sorted[i].hash, sorted[j].hash) <= maxHamming) {
                    parent[find(j)] = find(i)
                }
                j++
            }
        }
        return sorted.indices.groupBy(::find).values
            .filter { it.size > 1 }
            .map { members ->
                val photosInGroup = members.map { sorted[it] }
                val keep = photosInGroup.maxBy { it.sharpness }
                Group(keep.id, photosInGroup.filter { it.id != keep.id }.map { it.id })
            }
    }
}
