package com.jarrecky.mediaagent.domain.apps

/** A folder left behind by an app that is no longer installed. */
data class Leftover(
    /** Path relative to the shared storage root, e.g. "Android/media/com.example". */
    val path: String,
    val packageName: String,
    /** True when the folder is named after the package itself (Android/media); false for a known-folder guess. */
    val certain: Boolean,
)

object LeftoverFinder {
    /**
     * Top-level folders well-known apps create in the shared storage, and the app each belongs to.
     * Only used when that app is no longer installed.
     */
    val KNOWN_FOLDERS: Map<String, String> = mapOf(
        "WhatsApp" to "com.whatsapp",
        "WhatsApp Business" to "com.whatsapp.w4b",
        "Telegram" to "org.telegram.messenger",
        "Viber" to "com.viber.voip",
        "Signal" to "org.thoughtcrime.securesms",
        "Tencent" to "com.tencent.mm",
        "Snapchat" to "com.snapchat.android",
        "Messenger" to "com.facebook.orca",
        "Facebook" to "com.facebook.katana",
        "Shazam" to "com.shazam.android",
        "CamScanner" to "com.intsig.camscanner",
        "Zoom" to "us.zoom.videomeetings",
        "Skype" to "com.skype.raider",
        "TikTok" to "com.zhiliaoapp.musically",
        "Kwai" to "com.kwai.video",
        "Likee" to "video.like",
        "UCDownloads" to "com.UCMobile.intl",
        "Opera" to "com.opera.browser",
    )

    /**
     * @param mediaFolders names of the folders in Android/media (package names).
     * @param topFolders names of the folders in the storage root.
     * @param installed package names of installed apps.
     */
    fun find(mediaFolders: List<String>, topFolders: List<String>, installed: Set<String>): List<Leftover> {
        val fromMedia = mediaFolders
            .filter { it.contains('.') && it !in installed }
            .map { Leftover("Android/media/$it", it, certain = true) }
        val known = KNOWN_FOLDERS.mapKeys { it.key.lowercase() }
        val fromTop = topFolders.mapNotNull { name ->
            val pkg = known[name.lowercase()] ?: return@mapNotNull null
            if (pkg in installed) null else Leftover(name, pkg, certain = false)
        }
        return fromMedia + fromTop
    }
}
