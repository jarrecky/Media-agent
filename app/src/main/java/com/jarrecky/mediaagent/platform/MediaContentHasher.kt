package com.jarrecky.mediaagent.platform

import android.content.ContentResolver
import android.net.Uri
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Content hashes of gallery files, for finding exact copies. Read through the media database, so
 * no special access is needed. Full hashes are remembered for the app's lifetime, keyed by file
 * and size, so the duplicate list doesn't re-read the same files on every visit.
 */
class MediaContentHasher(private val resolver: ContentResolver) {
    private val fullCache = HashMap<String, String>()

    /** First and last 64 KB: tells most different files of the same size apart cheaply. */
    fun quickHash(uri: String, sizeBytes: Long): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        resolver.openFileDescriptor(Uri.parse(uri), "r")!!.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { input ->
                val channel = input.channel
                val buf = java.nio.ByteBuffer.allocate(CHUNK)
                channel.read(buf, 0)
                md.update(buf.array(), 0, buf.position())
                if (sizeBytes > CHUNK) {
                    buf.clear()
                    channel.read(buf, maxOf(0, sizeBytes - CHUNK))
                    md.update(buf.array(), 0, buf.position())
                }
            }
        }
        hex(md.digest())
    }.getOrNull()

    fun fullHash(uri: String, sizeBytes: Long): String? {
        val key = "$uri:$sizeBytes"
        synchronized(fullCache) { fullCache[key]?.let { return it } }
        val hash = runCatching {
            val md = MessageDigest.getInstance("SHA-256")
            resolver.openInputStream(Uri.parse(uri))!!.use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            hex(md.digest())
        }.getOrNull() ?: return null
        synchronized(fullCache) { fullCache[key] = hash }
        return hash
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private companion object {
        const val CHUNK = 64 * 1024
    }
}
