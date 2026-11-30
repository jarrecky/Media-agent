package com.jarrecky.mediaagent.domain.compression

import java.time.Instant
import java.time.ZoneId

/** "Videos older than N months that match none of my categories get level X." */
data class AgeRule(val months: Int, val action: VideoAction) {

    /** Videos taken before this moment count as old. Calendar months, so "15 months" means 15 months. */
    fun cutoff(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).minusMonths(months.toLong()).toInstant().toEpochMilli()

    /**
     * The level for one video. A matching category always wins (even "keep original");
     * otherwise old videos get the rule's level and others are left to the usual defaults (null).
     */
    fun decide(takenAt: Long, now: Long, zone: ZoneId, categoryAction: VideoAction?): VideoAction? = when {
        categoryAction != null -> categoryAction
        takenAt < cutoff(now, zone) -> action
        else -> null
    }
}
