package com.jarrecky.mediaagent.domain.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageTest {
    private val gb = 1_000_000_000L

    @Test
    fun `breakdown adds up to what is used`() {
        val b = StorageBreakdown.of(
            total = 256 * gb, free = 56 * gb, appsAndData = 60 * gb,
            images = 30 * gb, videos = 50 * gb, audio = 2 * gb, sharedTotal = 95 * gb, sharedAppData = 5 * gb,
        )
        assertEquals(b.used, b.segments.sumOf { it.bytes })
        assertEquals(8 * gb, b.segments.first { it.label == "Other files" }.bytes)
        assertEquals(50 * gb, b.segments.first { it.label == "System" }.bytes)
    }

    @Test
    fun `folder sizes include everything below them`() {
        val tree = FolderTree.build(
            listOf(
                FileEntry("DCIM/Camera/a.jpg", 3),
                FileEntry("DCIM/Camera/b.mp4", 100),
                FileEntry("DCIM/Screenshots/s.png", 1),
                FileEntry("Download/x.pdf", 20),
                FileEntry("notes.txt", 2),
            ),
        )
        assertEquals(126, tree.size(""))
        assertEquals(104, tree.size("DCIM"))
        assertEquals(listOf("DCIM" to 104L, "Download" to 20L), tree.subfolders(""))
        assertEquals(listOf("DCIM/Camera", "DCIM/Screenshots"), tree.subfolders("DCIM").map { it.first })
        assertEquals("b.mp4", FolderTree.nameOf(tree.largestFiles(1).single().path))
        assertEquals(listOf("notes.txt"), tree.filesIn("").map { it.path })
    }
}
