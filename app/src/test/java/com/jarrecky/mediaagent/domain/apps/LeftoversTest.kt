package com.jarrecky.mediaagent.domain.apps

import org.junit.Assert.assertEquals
import org.junit.Test

class LeftoversTest {
    @Test
    fun `media folders of uninstalled apps are certain leftovers`() {
        val found = LeftoverFinder.find(
            mediaFolders = listOf("com.whatsapp", "org.old.app", "notapackage"),
            topFolders = emptyList(),
            installed = setOf("com.whatsapp"),
        )
        assertEquals(listOf(Leftover("Android/media/org.old.app", "org.old.app", certain = true)), found)
    }

    @Test
    fun `known top folders count only when their app is gone`() {
        val found = LeftoverFinder.find(
            mediaFolders = emptyList(),
            topFolders = listOf("Telegram", "viber", "DCIM", "Download"),
            installed = setOf("org.telegram.messenger"),
        )
        assertEquals(listOf(Leftover("viber", "com.viber.voip", certain = false)), found)
    }
}
