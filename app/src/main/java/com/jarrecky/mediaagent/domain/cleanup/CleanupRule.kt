package com.jarrecky.mediaagent.domain.cleanup

/** Library-wide cleanup suggestions, each reviewed on the same kind of screen. */
enum class CleanupRule(val title: String) {
    /** Screenshots older than N days. */
    SCREENSHOTS("Old screenshots"),
}
