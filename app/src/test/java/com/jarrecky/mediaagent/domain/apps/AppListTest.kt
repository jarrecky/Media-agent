package com.jarrecky.mediaagent.domain.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppListTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1000 * day

    private fun app(name: String, size: Long?, lastUsedDaysAgo: Long?, installedDaysAgo: Long = 500, system: Boolean = false) =
        AppInfo("pkg.$name", name, system, now - installedDaysAgo * day, "1", size, 0, 0, lastUsedDaysAgo?.let { now - it * day })

    @Test
    fun `unused means not used for 90 days and not newly installed`() {
        assertTrue(AppList.isUnused(app("a", 1, 200), now))
        assertTrue(AppList.isUnused(app("a", 1, null), now))
        assertFalse(AppList.isUnused(app("a", 1, 10), now))
        assertFalse(AppList.isUnused(app("a", 1, null, installedDaysAgo = 5), now))
    }

    @Test
    fun `sorting and filters`() {
        val apps = listOf(app("Big", 900, 1), app("Old", 100, 300), app("Sys", 50, 1, system = true))
        assertEquals(listOf("Big", "Old"), AppList.arrange(apps, AppSort.SIZE, false, false, "", now).map { it.label })
        assertEquals(listOf("Old", "Big"), AppList.arrange(apps, AppSort.LAST_USED, false, false, "", now).map { it.label })
        assertEquals(listOf("Old"), AppList.arrange(apps, AppSort.SIZE, false, true, "", now).map { it.label })
        assertEquals(3, AppList.arrange(apps, AppSort.NAME, true, false, "", now).size)
        assertEquals(listOf("Sys"), AppList.arrange(apps, AppSort.NAME, true, false, "sy", now).map { it.label })
    }

    @Test
    fun `last used text`() {
        assertEquals("used 3 days ago", AppList.lastUsedText(now - 3 * day, now))
        assertEquals("used 5 months ago", AppList.lastUsedText(now - 150 * day, now))
        assertEquals("no record of use", AppList.lastUsedText(null, now))
    }
}

class CachesTest {
    @Test
    fun `small caches are counted but not listed`() {
        fun app(n: String, cache: Long) = AppInfo(n, n, false, 0, null, 1, 0, cache, null)
        val (listed, total) = Caches.summary(listOf(app("a", 500_000), app("b", 300_000_000), app("c", 5_000_000)))
        assertEquals(listOf("b", "c"), listed.map { it.label })
        assertEquals(305_500_000, total)
    }
}
