package com.jarrecky.mediaagent.domain.storage

/** One coloured part of the storage bar. */
data class StorageSegment(val label: String, val bytes: Long)

/**
 * What fills the phone, from Android's own counts. Apps include their data and caches; "other
 * files" is everything on the shared storage that isn't photos, videos, audio or app data
 * (documents, downloads, archives...); "system" is what remains (Android itself, the parts of
 * storage apps can't see).
 */
data class StorageBreakdown(val total: Long, val free: Long, val segments: List<StorageSegment>) {
    val used get() = total - free

    companion object {
        fun of(
            total: Long,
            free: Long,
            appsAndData: Long,
            images: Long,
            videos: Long,
            audio: Long,
            sharedTotal: Long,
            sharedAppData: Long,
        ): StorageBreakdown {
            val other = (sharedTotal - images - videos - audio - sharedAppData).coerceAtLeast(0)
            val system = (total - free - appsAndData - images - videos - audio - other).coerceAtLeast(0)
            return StorageBreakdown(
                total, free,
                listOf(
                    StorageSegment("Apps", appsAndData),
                    StorageSegment("Photos", images),
                    StorageSegment("Videos", videos),
                    StorageSegment("Audio", audio),
                    StorageSegment("Other files", other),
                    StorageSegment("System", system),
                ).filter { it.bytes > 0 },
            )
        }
    }
}

/** A file found by the storage scan. */
data class FileEntry(val path: String, val sizeBytes: Long)

/**
 * Sizes of all folders below a root, built from a list of files: each file's size is added to
 * every folder above it. Folder paths are relative to the root, without leading or trailing
 * slashes; "" is the root itself.
 */
class FolderTree(private val sizes: Map<String, Long>, private val children: Map<String, Set<String>>, val files: List<FileEntry>) {

    fun size(folder: String): Long = sizes[folder] ?: 0

    /** Direct subfolders of [folder], biggest first. */
    fun subfolders(folder: String): List<Pair<String, Long>> =
        children[folder].orEmpty().map { it to size(it) }.sortedByDescending { it.second }

    /** Files directly inside [folder], biggest first. */
    fun filesIn(folder: String): List<FileEntry> = files.filter { parentOf(it.path) == folder }.sortedByDescending { it.sizeBytes }

    fun largestFiles(n: Int): List<FileEntry> = files.sortedByDescending { it.sizeBytes }.take(n)

    companion object {
        fun build(files: List<FileEntry>): FolderTree {
            val sizes = HashMap<String, Long>()
            val children = HashMap<String, MutableSet<String>>()
            for (f in files) {
                var dir = parentOf(f.path)
                while (true) {
                    sizes[dir] = (sizes[dir] ?: 0) + f.sizeBytes
                    if (dir.isEmpty()) break
                    val parent = parentOf(dir)
                    children.getOrPut(parent) { mutableSetOf() } += dir
                    dir = parent
                }
            }
            return FolderTree(sizes, children, files)
        }

        fun parentOf(path: String): String = path.trim('/').substringBeforeLast('/', "")

        fun nameOf(path: String): String = path.trim('/').substringAfterLast('/')
    }
}
