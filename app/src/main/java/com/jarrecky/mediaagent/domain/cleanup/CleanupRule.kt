package com.jarrecky.mediaagent.domain.cleanup

/** What applying a rule does to the files the user marked. */
enum class CleanupAction {
    /** Move to the system trash. */
    TRASH,
    /** Make the file smaller in place (same name, album and date), keeping a backup for undo. */
    SLIM,
}

/** Library-wide cleanup suggestions, each reviewed on the same kind of screen. */
enum class CleanupRule(val title: String, val action: CleanupAction = CleanupAction.TRASH) {
    /** Screenshots older than N days. */
    SCREENSHOTS("Old screenshots"),

    /** Photos taken only to remember something (parking spot, price tag...), after N days. */
    TEMPORARY("Temporary photos"),

    /** The same picture stored more than once anywhere in the library. */
    DUPLICATES("Duplicates"),

    /** Old motion photos: remove the short video, keep the photo. */
    MOTION_PHOTOS("Motion photos", CleanupAction.SLIM),

    /** Old photos recompressed in place (same file, date and location). */
    OLD_PHOTOS("Old photos", CleanupAction.SLIM),
}
