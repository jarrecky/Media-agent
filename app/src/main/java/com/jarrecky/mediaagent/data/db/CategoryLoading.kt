package com.jarrecky.mediaagent.data.db

import com.jarrecky.mediaagent.domain.ai.Vectors
import com.jarrecky.mediaagent.domain.ai.VideoCategoryMatcher
import com.jarrecky.mediaagent.domain.compression.VideoAction

/** The user's categories with their example fingerprints, ready for [VideoCategoryMatcher]. */
suspend fun CategoryDao.loadForMatching(): List<VideoCategoryMatcher.Category> {
    val examples = allExamples().groupBy { it.categoryId }
    return all().map { cat ->
        VideoCategoryMatcher.Category(
            cat.id, cat.name, VideoAction.valueOf(cat.action),
            examples[cat.id].orEmpty().map { Vectors.fromBytes(it.embedding) },
        )
    }.filter { it.examples.isNotEmpty() }
}
