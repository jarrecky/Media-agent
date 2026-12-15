package com.jarrecky.mediaagent.domain.cleanup

/** A file considered by the exact-duplicate search. */
data class FileCandidate(val path: String, val sizeBytes: Long, val modifiedAt: Long)

/** Copies of one file: [keep] stays, [extra] are identical byte for byte. */
data class DuplicateSet(val keep: FileCandidate, val extra: List<FileCandidate>) {
    val wastedBytes get() = extra.sumOf { it.sizeBytes }
}

/**
 * Finds files that are identical byte for byte. Cheap checks first: only files of exactly the
 * same size can be equal; of those, only ones whose start and end match (a quick hash) get a
 * full hash. So big files are only read completely when they very likely are copies.
 */
object FileDuplicates {
    const val MIN_BYTES = 100_000L

    fun find(
        files: List<FileCandidate>,
        quickHash: (FileCandidate) -> String?,
        fullHash: (FileCandidate) -> String?,
    ): List<DuplicateSet> =
        files.filter { it.sizeBytes >= MIN_BYTES }
            .groupBy { it.sizeBytes }.values.filter { it.size > 1 }
            .flatMap { sameSize -> sameSize.groupBy(quickHash).filterKeys { it != null }.values.filter { it.size > 1 } }
            .flatMap { sameStart -> sameStart.groupBy(fullHash).filterKeys { it != null }.values.filter { it.size > 1 } }
            .map { copies ->
                val keep = keepOf(copies)
                DuplicateSet(keep, copies.filter { it !== keep })
            }
            .sortedByDescending { it.wastedBytes }

    /** The copy that arrived first stays (then the one with the shorter path). */
    fun keepOf(copies: List<FileCandidate>): FileCandidate =
        copies.minWith(compareBy<FileCandidate> { it.modifiedAt }.thenBy { it.path.count { c -> c == '/' } }.thenBy { it.path.length })
}
