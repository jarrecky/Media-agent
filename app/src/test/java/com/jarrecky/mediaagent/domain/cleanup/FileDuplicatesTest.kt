package com.jarrecky.mediaagent.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Test

class FileDuplicatesTest {
    private val content = mapOf(
        "Download/report.pdf" to "AAA",
        "Documents/report.pdf" to "AAA",
        "Download/report (1).pdf" to "AAA",
        "Music/song.mp3" to "BBB",
        "Music/other.mp3" to "BBX", // same size and start, different content
    )
    private fun f(path: String, modified: Long) = FileCandidate(path, 2_000_000, modified)

    @Test
    fun `identical files are grouped and the earliest copy is kept`() {
        val files = listOf(f("Download/report.pdf", 10), f("Documents/report.pdf", 5), f("Download/report (1).pdf", 20), f("Music/song.mp3", 1), f("Music/other.mp3", 1))
        val reads = mutableListOf<String>()
        val sets = FileDuplicates.find(files, quickHash = { content.getValue(it.path).take(2) }, fullHash = { reads += it.path; content.getValue(it.path) })
        assertEquals(1, sets.size)
        assertEquals("Documents/report.pdf", sets[0].keep.path)
        assertEquals(setOf("Download/report.pdf", "Download/report (1).pdf"), sets[0].extra.map { it.path }.toSet())
        assertEquals(4_000_000, sets[0].wastedBytes)
        // Full hashes only for files whose quick hash matched another file.
        assertEquals(5, reads.size)
    }

    @Test
    fun `files of different sizes are never read`() {
        var reads = 0
        val files = listOf(FileCandidate("a", 200_000, 0), FileCandidate("b", 300_000, 0))
        FileDuplicates.find(files, { reads++; "x" }, { reads++; "x" })
        assertEquals(0, reads)
    }
}
