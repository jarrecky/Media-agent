package com.jarrecky.mediaagent.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun formatBytes(bytes: Long): String {
    val kb = 1024.0
    return when {
        bytes >= kb * kb * kb -> String.format(Locale.US, "%.1f GB", bytes / (kb * kb * kb))
        bytes >= kb * kb -> String.format(Locale.US, "%.0f MB", bytes / (kb * kb))
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/** "14–16 Nov 2026", "30 Nov – 2 Dec 2026", "28 Dec 2025 – 2 Jan 2026". */
fun formatDateRange(startMs: Long, endMs: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    val a = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
    val b = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate()
    val dayMonthYear = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    val dayMonth = DateTimeFormatter.ofPattern("d MMM", locale)
    return when {
        a == b -> a.format(dayMonthYear)
        a.year != b.year -> "${a.format(dayMonthYear)} – ${b.format(dayMonthYear)}"
        a.month != b.month -> "${a.format(dayMonth)} – ${b.format(dayMonthYear)}"
        else -> "${a.dayOfMonth}–${b.format(dayMonthYear)}"
    }
}

/** Folder names must not contain path separators or characters some file systems reject. */
fun sanitizeFolderName(name: String): String =
    name.replace(Regex("""[\\/:*?"<>|]"""), " ").replace(Regex("\\s+"), " ").trim().take(80).ifEmpty { "Event" }

fun com.jarrecky.mediaagent.domain.compression.VideoAction.label(): String = when (this) {
    com.jarrecky.mediaagent.domain.compression.VideoAction.KEEP_ORIGINAL -> "Keep original"
    com.jarrecky.mediaagent.domain.compression.VideoAction.COMPRESS_LIGHT -> "Light compression (full HD, high quality)"
    com.jarrecky.mediaagent.domain.compression.VideoAction.COMPRESS_MEDIUM -> "Medium compression (720p)"
    com.jarrecky.mediaagent.domain.compression.VideoAction.COMPRESS_HIGH -> "High compression (480p, smallest)"
    com.jarrecky.mediaagent.domain.compression.VideoAction.DELETE -> "Delete video"
}
