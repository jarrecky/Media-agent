package com.jarrecky.mediaagent.platform

import android.os.Environment
import com.jarrecky.mediaagent.domain.cleanup.DuplicateSet
import com.jarrecky.mediaagent.domain.cleanup.FileCandidate
import com.jarrecky.mediaagent.domain.cleanup.FileDuplicates
import com.jarrecky.mediaagent.domain.protection.ProtectionRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** Byte-identical files anywhere in the shared storage (needs "All files access"). */
class DuplicateFileScanner(private val protection: ProtectionChecker) {
    private val root: File get() = Environment.getExternalStorageDirectory()

    suspend fun scan(onProgress: (String) -> Unit = {}): List<DuplicateSet> = withContext(Dispatchers.IO) {
        if (!AdvancedAccess.hasAllFiles()) return@withContext emptyList()
        val rules = protection.rules()
        val rootPath = root.absolutePath
        val files = root.walkTopDown()
            .onEnter { !it.name.startsWith(".MediaAgentRecycleBin") }
            .filter { it.isFile && it.length() >= FileDuplicates.MIN_BYTES }
            .map { FileCandidate(it.absolutePath.removePrefix(rootPath).trimStart('/'), it.length(), it.lastModified()) }
            .filter { c -> rules.folders.none { ProtectionRules.inFolder(c.path.substringBeforeLast('/', ""), it) } }
            .toList()
        onProgress("Comparing ${files.size} files…")
        FileDuplicates.find(files, quickHash = ::quickHash, fullHash = ::fullHash)
    }

    fun fileOf(c: FileCandidate) = File(root, c.path)

    /** First and last 64 KB: enough to tell most different files apart without reading them whole. */
    private fun quickHash(c: FileCandidate): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(fileOf(c), "r").use { f ->
            val buf = ByteArray(CHUNK)
            md.update(buf, 0, f.read(buf))
            if (f.length() > CHUNK) {
                f.seek(maxOf(0, f.length() - CHUNK))
                md.update(buf, 0, f.read(buf))
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun fullHash(c: FileCandidate): String? = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        fileOf(c).inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    companion object {
        private const val CHUNK = 64 * 1024
    }
}
