package com.jarrecky.mediaagent.domain.cleanup

/** Library-wide cleanup suggestions, each reviewed on the same kind of screen. */
enum class CleanupRule(val title: String) {
    /** Screenshots older than N days. */
    SCREENSHOTS("Old screenshots"),

    /** Photos taken only to remember something (parking spot, price tag...), after N days. */
    TEMPORARY("Temporary photos"),

    /** The same picture stored more than once anywhere in the library. */
    DUPLICATES("Duplicates"),
}
