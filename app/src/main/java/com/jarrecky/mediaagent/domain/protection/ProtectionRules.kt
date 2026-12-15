package com.jarrecky.mediaagent.domain.protection

/**
 * "Never touch" rules. A file is protected when it is a favourite (if that rule is on), lies in
 * a protected folder (or a subfolder of one), or is a video matching a protected category.
 * Protected files are never suggested or changed by automatic rules; the user can still act on
 * them by hand.
 */
data class ProtectionRules(
    val favorites: Boolean,
    val folders: List<String>,
    val categoryIds: Set<Long>,
) {
    fun protectsFile(isFavorite: Boolean, relativePath: String?): Boolean =
        (favorites && isFavorite) || (relativePath != null && folders.any { inFolder(relativePath, it) })

    companion object {
        /** "Pictures/Family/2024/" is inside "Pictures/Family/"; "Pictures/Family2/" is not. */
        fun inFolder(path: String, folder: String): Boolean {
            val p = path.trimEnd('/') + "/"
            val f = folder.trimEnd('/') + "/"
            return p.startsWith(f, ignoreCase = true)
        }
    }
}
