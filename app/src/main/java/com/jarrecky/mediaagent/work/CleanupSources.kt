package com.jarrecky.mediaagent.work

import com.jarrecky.mediaagent.data.db.AppDatabase
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.settings.SettingsRepository
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.domain.cleanup.LibraryDuplicates
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
import com.jarrecky.mediaagent.platform.ProtectionChecker

/** A group of files on a cleanup screen; [preselected] ones start marked for removal. */
data class CleanupSection(
    val title: String,
    val subtitle: String,
    val items: List<MediaEntity>,
    val preselected: Boolean,
    /** Shown first and never removed, e.g. the copy of a duplicate group that is kept. */
    val reference: MediaEntity? = null,
    /** Space freed by applying the rule to an item (the whole file, or only the part removed). */
    val savings: (MediaEntity) -> Long = { it.sizeBytes },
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
        CleanupRule.DUPLICATES -> duplicates()
        CleanupRule.MOTION_PHOTOS -> motionPhotos(now)
        CleanupRule.OLD_PHOTOS -> oldPhotos(now)
    }

    /** The biggest old JPEGs worth recompressing, [MAX_OLD_PHOTOS] per visit. */
    private suspend fun oldPhotos(now: Long): List<CleanupSection> {
        val s = settings.current()
        if (!s.photosEnabled) return emptyList()
        val cutoff = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
            .minusMonths(s.photoMonths.toLong()).toInstant().toEpochMilli()
        val level = s.photoLevel
        val items = unprotected(db.media().oldPhotoCandidates(cutoff, MIN_PHOTO_BYTES, MAX_OLD_PHOTOS * 3))
            .filter { PhotoLevel.worthIt(it.sizeBytes, it.width, it.height, level) }
            .take(MAX_OLD_PHOTOS)
        return listOfNotNull(
            CleanupSection(
                "Photos older than ${s.photoMonths} months · ${level.name.lowercase()} compression",
                "Recompressed in place: same file, name, album, date and location. Savings are estimates. " +
                    "Tap a photo to look at it first. You can undo for ${com.jarrecky.mediaagent.data.log.BACKUP_DAYS} days in History.",
                items, preselected = true,
                savings = { (it.sizeBytes - level.estimateBytes(it.width, it.height)).coerceAtLeast(0) },
            ).takeIf { items.isNotEmpty() },
        )
    }

    private suspend fun motionPhotos(now: Long): List<CleanupSection> {
        val s = settings.current()
        if (!s.motionEnabled) return emptyList()
        val cutoff = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
            .minusMonths(s.motionMonths.toLong()).toInstant().toEpochMilli()
        val items = unprotected(db.media().motionCandidates(cutoff))
        return listOfNotNull(
            CleanupSection(
                "Motion photos older than ${s.motionMonths} months",
                "Only the few seconds of video are removed; the photo, its date, location and album stay. " +
                    "Favourites stay moving. You can undo for ${com.jarrecky.mediaagent.data.log.BACKUP_DAYS} days in History.",
                items, preselected = true, savings = { it.motionBytes ?: 0 },
            ).takeIf { items.isNotEmpty() },
        )
    }

    /**
     * Groups of the same picture, the best copy kept and the others pre-marked. Largest savings
     * first, at most [MAX_DUPLICATE_GROUPS] groups per visit to keep the screen manageable.
     */
    private suspend fun duplicates(): List<CleanupSection> {
        if (!settings.current().duplicatesEnabled) return emptyList()
        val groups = LibraryDuplicates.groups(db.media().hashedPhotos())
        if (groups.isEmpty()) return emptyList()
        val kept = db.reviewDecisions().keptIds(CleanupRule.DUPLICATES.name).toSet()
        val inPendingEvents = db.media().idsInPendingEvents().toSet()
        val allIds = groups.flatten().map { it.id }
        val entities = db.media().byIds(allIds).associateBy { it.id }
        val paths = protection.relativePaths(allIds)
        val protectedIds = protection.protectedIds(entities.values.toList())

        return groups.mapNotNull { group ->
            val keep = LibraryDuplicates.best(group) { paths[it.id]?.startsWith("DCIM/Camera", ignoreCase = true) == true }
            val removable = group.filter {
                it.id != keep.id && it.id !in protectedIds && it.id !in kept && it.id !in inPendingEvents
            }.mapNotNull { entities[it.id] }
            val reference = entities[keep.id] ?: return@mapNotNull null
            if (removable.isEmpty()) return@mapNotNull null
            CleanupSection(
                "Same picture · ${group.size} copies",
                "Keeping the copy in ${paths[keep.id]?.trimEnd('/') ?: "its folder"}; the others are marked for removal.",
                removable, preselected = true, reference = reference,
            )
        }.sortedByDescending { s -> s.items.sumOf { it.sizeBytes } }.take(MAX_DUPLICATE_GROUPS)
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
        val sections = sections(rule, now).filter { it.preselected }
        return sections.sumOf { it.items.size } to sections.sumOf { s -> s.items.sumOf { s.savings(it) } }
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
        private const val MAX_DUPLICATE_GROUPS = 50
        private const val MAX_OLD_PHOTOS = 50
        private const val MIN_PHOTO_BYTES = 1_500_000L
    }
}
