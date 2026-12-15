package com.jarrecky.mediaagent.domain.protection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionRulesTest {
    private val rules = ProtectionRules(favorites = true, folders = listOf("Pictures/Family/"), categoryIds = emptySet())

    @Test
    fun `favourites are protected when the rule is on`() {
        assertTrue(rules.protectsFile(isFavorite = true, relativePath = "DCIM/Camera/"))
        assertFalse(rules.copy(favorites = false).protectsFile(isFavorite = true, relativePath = "DCIM/Camera/"))
    }

    @Test
    fun `protected folders include their subfolders only`() {
        assertTrue(rules.protectsFile(false, "Pictures/Family/"))
        assertTrue(rules.protectsFile(false, "Pictures/Family/2024/"))
        assertTrue(rules.protectsFile(false, "pictures/family")) // case and trailing slash
        assertFalse(rules.protectsFile(false, "Pictures/Family2/"))
        assertFalse(rules.protectsFile(false, "DCIM/Camera/"))
        assertFalse(rules.protectsFile(false, null))
    }
}
