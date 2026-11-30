package com.jarrecky.mediaagent.domain.ai

import com.jarrecky.mediaagent.domain.compression.VideoAction

/**
 * Matches a video against the user's own categories, each defined by a few example videos
 * (no text, no built-in labels). A video belongs to the category whose closest example is
 * most similar, provided that is clearly a match and clearly better than any category that
 * would choose a different level.
 */
object VideoCategoryMatcher {
    /** SigLIP 2 cosine: the same kind of scene scores ~0.8-0.95, unrelated pictures 0.55-0.73. */
    const val MIN_SIMILARITY = 0.76f
    /** Required lead over the best category with a different level. */
    const val MIN_MARGIN = 0.02f

    data class Category(val id: Long, val name: String, val action: VideoAction, val examples: List<FloatArray>)

    data class Match(val category: Category, val similarity: Float)

    fun match(video: FloatArray, categories: List<Category>): Match? {
        val v = Vectors.normalized(video)
        val scored = categories
            .filter { it.examples.isNotEmpty() }
            .map { c -> Match(c, c.examples.maxOf { Vectors.dot(v, Vectors.normalized(it)) }) }
            .sortedByDescending { it.similarity }
        val best = scored.firstOrNull() ?: return null
        if (best.similarity < MIN_SIMILARITY) return null
        val rival = scored.firstOrNull { it.category.action != best.category.action }
        if (rival != null && best.similarity - rival.similarity < MIN_MARGIN) return null
        return best
    }
}
