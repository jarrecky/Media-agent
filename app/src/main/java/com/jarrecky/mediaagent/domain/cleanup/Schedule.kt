package com.jarrecky.mediaagent.domain.cleanup

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

@kotlinx.serialization.Serializable
enum class ScheduleFrequency(val days: Long?) { OFF(null), DAILY(1), WEEKLY(7) }

/** What scheduled cleanups do, and when. */
@kotlinx.serialization.Serializable
data class CleanupSchedule(
    val frequency: ScheduleFrequency = ScheduleFrequency.OFF,
    val hour: Int = 3,
    val screenshots: Boolean = true,
    val temporary: Boolean = true,
    val leftovers: Boolean = true,
    val photoDuplicates: Boolean = false,
    val fileDuplicates: Boolean = false,
) {
    /** The worker wakes up daily; a weekly schedule runs only if a week passed since the last run. */
    fun isDue(lastRunAt: Long, now: Long): Boolean {
        val days = frequency.days ?: return false
        // Allow a little slack: WorkManager may wake up an hour or two early or late.
        return now - lastRunAt >= Duration.ofDays(days).minusHours(3).toMillis()
    }

    /** Time from [now] until the next [hour] o'clock, for the daily wake-up. */
    fun delayUntilNextRun(now: Long, zone: ZoneId): Duration {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        var next = t.withHour(hour).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(t)) next = next.plusDays(1)
        return Duration.between(t, next)
    }
}
