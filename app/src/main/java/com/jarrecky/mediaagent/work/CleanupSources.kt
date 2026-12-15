package com.jarrecky.mediaagent.work

import com.jarrecky.mediaagent.data.db.AppDatabase
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.settings.SettingsRepository
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.platform.ProtectionChecker

/** A group of files on a cleanup screen; [preselected] ones start marked for removal. */
data class CleanupSection(
    val title: String,
    val subtitle: String,
    val items: List<MediaEntity>,
    val preselected: Boolean,
)

/** What each cleanup rule suggests right now. Protected files are never included. */
class CleanupSources(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val protection: ProtectionChecker,
) {
    suspend fun sections(rule: CleanupRule, now: Long = System.currentTimeMillis()): List<CleanupSection> = when (rule) {
        CleanupRule.SCREENSHOTS -> screenshots(now)
        CleanupRule.TEMPORARY -> temporary(now)
    }

    private suspend fun temporary(now: Long): List<CleanupSection> {
        val s = settings.current()
        if (!s.temporaryEnabled) return emptyList()
        val items = unprotected(db.media().temporaryCandidates(now - s.temporaryDays * DAY))
        return listOfNotNull(
            CleanupSection(
                "Taken to remember something",
                "Parking spots, price tags, timetables, whiteboards, or photos you marked as temporary, " +
                    "more than ${s.temporaryDays} days ago. Marked for removal; tap \u21ba to keep one.",
                items, preselected = true,
            ).takeIf { items.isNotEmpty() },
        )
    }

    /** How many files the rule would remove by default, and their size. */
    suspend fun suggested(rule: CleanupRule, now: Long = System.currentTimeMillis()): Pair<Int, Long> {
        val items = sections(rule, now).filter { it.preselected }.flatMap { it.items }
        return items.size to items.sumOf { it.sizeBytes }
    }

    private suspend fun screenshots(now: Long): List<CleanupSection> {
        val s = settings.current()
        if (!s.screenshotsEnabled) return emptyList()
        val cutoff = now - s.screenshotDays * DAY
        val all = unprotected(db.media().screenshotCandidates(cutoff))
        val (withCode, plain) = all.partition { it.hasCode == true }
        return listOfNotNull(
            CleanupSection(
                "Screenshots older than ${s.screenshotDays} days",
                "Marked for removal. Tap ↺ under one to keep it.",
                plain, preselected = true,
            ).takeIf { plain.isNotEmpty() },
            CleanupSection(
                "With a QR code or barcode",
                "Tickets, boarding passes or vouchers are often screenshots. These are kept unless you remove them.",
                withCode, preselected = false,
            ).takeIf { withCode.isNotEmpty() },
        )
    }

    private suspend fun unprotected(items: List<MediaEntity>): List<MediaEntity> {
        val protectedIds = protection.protectedIds(items)
        return items.filter { it.id !in protectedIds }
    }

    companion object {
        private const val DAY = 24 * 60 * 60 * 1000L
    }
}
