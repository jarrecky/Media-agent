package com.jarrecky.mediaagent.platform

import android.util.Size
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import coil3.toAndroidUri

/**
 * Thumbnails of gallery photos and videos come from Android's own thumbnail store (the one the
 * gallery app uses) instead of decoding the whole file: a grid of the biggest photos in the
 * library would otherwise read hundreds of megabytes. Large requests (an image shown big) and
 * anything Android can't make a thumbnail for fall through to Coil's normal loading.
 */
class MediaThumbnailFetcher(
    private val uri: android.net.Uri,
    private val options: Options,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val w = options.size.width.pxOrElse { DEFAULT_SIDE }
        val h = options.size.height.pxOrElse { DEFAULT_SIDE }
        if (maxOf(w, h) > MAX_SIDE) return null
        val bitmap = try {
            options.context.contentResolver.loadThumbnail(uri, Size(w.coerceAtLeast(1), h.coerceAtLeast(1)), null)
        } catch (e: Exception) {
            null
        } ?: return null
        return ImageFetchResult(bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != "content" || data.authority != "media") return null
            return MediaThumbnailFetcher(data.toAndroidUri(), options)
        }
    }

    private companion object {
        const val DEFAULT_SIDE = 512
        /** Above this the picture is shown big, so the real file is decoded. */
        const val MAX_SIDE = 1024
    }
}
