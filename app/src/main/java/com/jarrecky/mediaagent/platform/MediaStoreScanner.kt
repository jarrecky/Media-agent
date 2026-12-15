package com.jarrecky.mediaagent.platform

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.domain.Geo
import com.jarrecky.mediaagent.domain.LatLon

/**
 * Reads photos and videos from MediaStore, page by page so a 50 000-item library never has
 * to fit in memory at once. GPS is read from the files themselves (EXIF for photos, the
 * MP4 location atom for videos) because MediaStore's own latitude/longitude columns are
 * no longer filled in on modern Android.
 */
class MediaStoreScanner(private val context: Context) {

    private val resolver get() = context.contentResolver

    private val imagesUri: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val videosUri: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private val projection = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.MIME_TYPE,
        MediaStore.MediaColumns.DATE_TAKEN,
        MediaStore.MediaColumns.DATE_ADDED,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT,
        MediaStore.MediaColumns.DURATION,
    )

    /** Media added to the device after [addedAfterSec] (MediaStore DATE_ADDED, seconds). */
    suspend fun addedAfter(addedAfterSec: Long, onPage: suspend (List<MediaEntity>) -> Unit): Long {
        var maxAdded = addedAfterSec
        for (collection in listOf(imagesUri, videosUri)) {
            query(collection, "${MediaStore.MediaColumns.DATE_ADDED} > ?", arrayOf(addedAfterSec.toString())) { page, pageMaxAdded ->
                maxAdded = maxOf(maxAdded, pageMaxAdded)
                onPage(page)
            }
        }
        return maxAdded
    }

    /** Media taken in [fromMs, toMs). Used for the month-by-month backlog scan. */
    suspend fun takenBetween(fromMs: Long, toMs: Long, onPage: suspend (List<MediaEntity>) -> Unit) {
        for (collection in listOf(imagesUri, videosUri)) {
            query(
                collection,
                "${MediaStore.MediaColumns.DATE_TAKEN} >= ? AND ${MediaStore.MediaColumns.DATE_TAKEN} < ?",
                arrayOf(fromMs.toString(), toMs.toString()),
            ) { page, _ -> onPage(page) }
        }
    }

    fun oldestTakenAt(): Long? = listOf(imagesUri, videosUri).mapNotNull { uri ->
        resolver.query(
            uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN),
            Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DATE_TAKEN} > 0")
                putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns.DATE_TAKEN))
                putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_ASCENDING)
                putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 1)
            },
            null,
        )?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }
    }.minOrNull()

    /**
     * Location + time of up to [maxSamples] photos spread evenly over the whole library,
     * for finding "home" without reading the GPS of every single photo.
     */
    fun sampleLocations(maxSamples: Int = 400): List<Pair<LatLon, Long>> {
        val all = mutableListOf<Pair<Long, Long>>() // id, takenAt
        resolver.query(
            imagesUri,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_TAKEN),
            null, null, "${MediaStore.MediaColumns.DATE_TAKEN} ASC",
        )?.use { c -> while (c.moveToNext()) all += c.getLong(0) to c.getLong(1) }
        if (all.isEmpty()) return emptyList()
        val step = maxOf(1, all.size / maxSamples)
        return all.indices.step(step).mapNotNull { i ->
            val (id, taken) = all[i]
            imageLocation(ContentUris.withAppendedId(imagesUri, id))?.let { it to taken }
        }
    }

    private suspend fun query(
        collection: Uri,
        selection: String,
        args: Array<String>,
        pageSize: Int = 500,
        onPage: suspend (List<MediaEntity>, Long) -> Unit,
    ) {
        var offset = 0
        val isVideo = collection == videosUri
        while (true) {
            val queryArgs = Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.MediaColumns._ID))
                putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, pageSize)
                putInt(android.content.ContentResolver.QUERY_ARG_OFFSET, offset)
            }
            val page = mutableListOf<MediaEntity>()
            var maxAdded = 0L
            resolver.query(collection, projection, queryArgs, null)?.use { c ->
                while (c.moveToNext()) {
                    maxAdded = maxOf(maxAdded, c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)))
                    page += toEntity(c, collection, isVideo)
                }
            }
            if (page.isNotEmpty()) onPage(page, maxAdded)
            if (page.size < pageSize) break
            offset += pageSize
        }
    }

    /** One photo or video by its MediaStore id (with date and location), or null if it isn't there. */
    fun single(id: Long): MediaEntity? {
        for ((collection, isVideo) in listOf(imagesUri to false, videosUri to true)) {
            resolver.query(collection, projection, "${MediaStore.MediaColumns._ID} = ?", arrayOf(id.toString()), null)?.use { c ->
                if (c.moveToFirst()) return toEntity(c, collection, isVideo)
            }
        }
        return null
    }

    private fun toEntity(c: Cursor, collection: Uri, isVideo: Boolean): MediaEntity {
        val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
        val uri = ContentUris.withAppendedId(collection, id)
        val name = c.getString(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)) ?: ""
        val taken = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)).takeIf { it > 0 }
            ?: (c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)) * 1000)
        val location = if (isVideo) videoLocation(uri) else imageLocation(uri)
        return MediaEntity(
            id = id,
            uri = uri.toString(),
            displayName = name,
            mimeType = c.getString(c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)) ?: "",
            isVideo = isVideo,
            takenAt = taken,
            sizeBytes = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)),
            width = c.getInt(c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)),
            height = c.getInt(c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)),
            durationMs = c.getLong(c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)),
            latitude = location?.lat,
            longitude = location?.lon,
            generated = name.contains(COMPRESSED_SUFFIX),
        )
    }

    /** Needs ACCESS_MEDIA_LOCATION, otherwise Android strips the GPS tags before we see them. */
    private fun imageLocation(uri: Uri): LatLon? = try {
        resolver.openInputStream(MediaStore.setRequireOriginal(uri))?.use { stream ->
            ExifInterface(stream).latLong?.let { (lat, lon) -> LatLon(lat, lon).takeIf { Geo.isValid(lat, lon) } }
        }
    } catch (e: Exception) {
        Log.d(TAG, "No EXIF location for $uri: ${e.message}")
        null
    }

    private fun videoLocation(uri: Uri): LatLon? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, MediaStore.setRequireOriginal(uri))
            Geo.parseIso6709(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
        } catch (e: Exception) {
            Log.d(TAG, "No video location for $uri: ${e.message}")
            null
        } finally {
            retriever.release()
        }
    }

    companion object {
        private const val TAG = "MediaStoreScanner"
        const val COMPRESSED_SUFFIX = "_compressed"
    }
}
