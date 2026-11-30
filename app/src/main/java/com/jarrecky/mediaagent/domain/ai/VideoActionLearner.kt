package com.jarrecky.mediaagent.domain.ai

import com.jarrecky.mediaagent.domain.compression.VideoAction

/**
 * Learns which compression level the user picks for which kind of video, without any
 * built-in categories: every applied choice is stored with the video's SigLIP fingerprint,
 * and a new video gets the level the user chose for the most similar past videos.
 *
 * Similarity is the cosine between fingerprints. Measured on SigLIP 2: the same scene
 * scores ~0.95, the same kind of subject ~0.8, unrelated pictures 0.55-0.73.
 */
object VideoActionLearner {
    const val MIN_SIMILARITY = 0.78f
    const val MIN_EXAMPLES = 2
    const val MIN_AGREEMENT = 0.6f
    private const val K = 7

    data class Example(val embedding: FloatArray, val action: VideoAction)

    data class Suggestion(
        val action: VideoAction,
        /** How many similar past videos support it. */
        val basedOn: Int,
        /** Share of the similarity-weighted vote (0..1). */
        val agreement: Float,
    )

    /** Null when there aren't enough similar past videos, or they disagree. */
    fun suggest(video: FloatArray, examples: List<Example>): Suggestion? {
        val v = Vectors.normalized(video)
        val neighbours = examples
            .filter { it.action != VideoAction.DELETE } // never propose deleting on its own
            .map { it to Vectors.dot(v, Vectors.normalized(it.embedding)) }
            .filter { it.second >= MIN_SIMILARITY }
            .sortedByDescending { it.second }
            .take(K)
        if (neighbours.size < MIN_EXAMPLES) return null

        // Closer videos count more: weight = how far above the "unrelated" range they are.
        val votes = neighbours.groupBy({ it.first.action }, { it.second - 0.7f }).mapValues { it.value.sum() }
        val total = votes.values.sum()
        val (best, weight) = votes.maxBy { it.value }
        val agreement = weight / total
        if (agreement < MIN_AGREEMENT) return null
        return Suggestion(best, neighbours.count { it.first.action == best }, agreement)
    }
}
