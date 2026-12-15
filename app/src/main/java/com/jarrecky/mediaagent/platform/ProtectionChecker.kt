package com.jarrecky.mediaagent.platform

import android.content.Context
import android.provider.MediaStore
import com.jarrecky.mediaagent.data.db.AppDatabase
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.loadForMatching
import com.jarrecky.mediaagent.data.settings.SettingsRepository
import com.jarrecky.mediaagent.domain.ai.Vectors
import com.jarrecky.mediaagent.domain.ai.VideoCategoryMatcher
import com.jarrecky.mediaagent.domain.protection.ProtectionRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Applies [ProtectionRules] to media. Favourite flags and folders are read live from Android's
 * media database, so marking a photo as favourite in the gallery protects it right away.
 */
class ProtectionChecker(
    private val context: Context,
    private val settings: SettingsRepository,
    private val db: AppDatabase,
) {
    suspend fun rules(): ProtectionRules {
        val s = settings.current()
        return ProtectionRules(s.protectFavorites, s.protectedFolders, s.protectedCategoryIds)
    }

    /** Ids of the given media that are protected. */
    suspend fun protectedIds(media: List<MediaEntity>): Set<Long> = withContext(Dispatchers.IO) {
        if (media.isEmpty()) return@withContext emptySet()
        val rules = rules()
        val result = HashSet<Long>()
        if (rules.favorites || rules.folders.isNotEmpty()) {
            for ((isVideo, group) in media.groupBy { it.isVideo }) {
                val collection = if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                group.chunked(500).forEach { chunk ->
                    val ids = chunk.joinToString(",") { it.id.toString() }
                    context.contentResolver.query(
                        collection,
                        arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_FAVORITE, MediaStore.MediaColumns.RELATIVE_PATH),
                        "${MediaStore.MediaColumns._ID} IN ($ids)", null, null,
                    )?.use { c ->
                        while (c.moveToNext()) {
                            if (rules.protectsFile(c.getInt(1) == 1, c.getString(2))) result += c.getLong(0)
                        }
                    }
                }
            }
        }
        if (rules.categoryIds.isNotEmpty()) {
            // Same matching as everywhere else: a video belongs to at most one category.
            val categories = db.categories().loadForMatching()
            for (v in media) {
                val emb = v.videoEmbedding ?: continue
                val match = VideoCategoryMatcher.match(Vectors.fromBytes(emb), categories) ?: continue
                if (match.category.id in rules.categoryIds) result += v.id
            }
        }
        result
    }

    /** Each photo's folder (e.g. "DCIM/Camera/"), read live from Android's media database. */
    suspend fun relativePaths(photoIds: List<Long>): Map<Long, String> = withContext(Dispatchers.IO) {
        val result = HashMap<Long, String>()
        photoIds.chunked(500).forEach { chunk ->
            context.contentResolver.query(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH),
                "${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",")})", null, null,
            )?.use { c -> while (c.moveToNext()) c.getString(1)?.let { result[c.getLong(0)] = it } }
        }
        result
    }

    /** Folders that contain photos or videos, with how many, for choosing protected folders. */
    suspend fun folders(): List<Pair<String, Int>> = withContext(Dispatchers.IO) {
        val counts = HashMap<String, Int>()
        for (collection in listOf(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL),
        )) {
            context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { counts[it] = (counts[it] ?: 0) + 1 }
            }
        }
        counts.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }
}
