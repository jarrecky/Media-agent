package com.jarrecky.mediaagent.domain.apps

/** What the app manager shows about an installed app. Sizes and lastUsed need usage access. */
data class AppInfo(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val installedAt: Long,
    val versionName: String?,
    val appBytes: Long?,
    val dataBytes: Long?,
    val cacheBytes: Long?,
    /** Null when Android has no record of it being used (usage history covers up to ~2 years). */
    val lastUsedAt: Long?,
) {
    val totalBytes: Long? get() = if (appBytes == null) null else appBytes + (dataBytes ?: 0)
}

enum class AppSort(val label: String) { SIZE("Size"), LAST_USED("Last used"), NAME("Name"), INSTALLED("Installed") }

object AppList {
    const val UNUSED_DAYS = 90L
    private const val DAY = 24 * 60 * 60 * 1000L

    /** Not used for [UNUSED_DAYS] (and installed at least that long ago, so new apps don't count). */
    fun isUnused(app: AppInfo, now: Long): Boolean =
        now - app.installedAt > UNUSED_DAYS * DAY && (app.lastUsedAt == null || now - app.lastUsedAt > UNUSED_DAYS * DAY)

    fun arrange(apps: List<AppInfo>, sort: AppSort, showSystem: Boolean, onlyUnused: Boolean, query: String, now: Long): List<AppInfo> =
        apps.asSequence()
            .filter { showSystem || !it.isSystem }
            .filter { !onlyUnused || isUnused(it, now) }
            .filter { query.isBlank() || it.label.contains(query, ignoreCase = true) || it.packageName.contains(query, ignoreCase = true) }
            .sortedWith(
                when (sort) {
                    AppSort.SIZE -> compareByDescending { it.totalBytes ?: -1 }
                    AppSort.LAST_USED -> compareBy { it.lastUsedAt ?: Long.MIN_VALUE } // least recently used first
                    AppSort.NAME -> compareBy { it.label.lowercase() }
                    AppSort.INSTALLED -> compareByDescending { it.installedAt }
                },
            ).toList()

    /** "today", "3 days ago", "5 months ago", "over a year ago", "no record". */
    fun lastUsedText(lastUsedAt: Long?, now: Long): String {
        if (lastUsedAt == null || lastUsedAt <= 0) return "no record of use"
        val days = (now - lastUsedAt) / DAY
        return when {
            days < 1 -> "used today"
            days < 2 -> "used yesterday"
            days < 31 -> "used $days days ago"
            days < 365 -> "used ${days / 30} months ago"
            else -> "used over a year ago"
        }
    }
}

object Caches {
    /** Caches below this aren't worth listing. */
    const val MIN_BYTES = 1_000_000L

    /** Apps with a noticeable cache, biggest first, and the total of all caches. */
    fun summary(apps: List<AppInfo>): Pair<List<AppInfo>, Long> =
        apps.filter { (it.cacheBytes ?: 0) >= MIN_BYTES }.sortedByDescending { it.cacheBytes } to apps.sumOf { it.cacheBytes ?: 0 }
}
