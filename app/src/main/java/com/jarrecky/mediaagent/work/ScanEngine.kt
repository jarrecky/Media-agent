package com.jarrecky.mediaagent.work

import android.net.Uri
import android.util.Log
import com.jarrecky.mediaagent.data.db.AppDatabase
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.data.db.EventStatus
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.Suggestion
import com.jarrecky.mediaagent.data.settings.SettingsRepository
import com.jarrecky.mediaagent.domain.EventDetectionConfig
import com.jarrecky.mediaagent.domain.EventDetector
import com.jarrecky.mediaagent.domain.HomeDetector
import com.jarrecky.mediaagent.domain.LatLon
import com.jarrecky.mediaagent.domain.MediaPoint
import com.jarrecky.mediaagent.domain.analysis.AnalyzedPhoto
import com.jarrecky.mediaagent.domain.analysis.BlurDetector
import com.jarrecky.mediaagent.domain.analysis.DuplicateFinder
import com.jarrecky.mediaagent.platform.MediaStoreScanner
import com.jarrecky.mediaagent.platform.PhotoAnalyzer
import com.jarrecky.mediaagent.platform.PlaceNamer
import com.jarrecky.mediaagent.ui.formatDateRange
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * One background pass: find new media, scan one more slice of the old library, detect
 * events, analyse their photos and notify. Safe to run as often as you like; every step
 * picks up where the previous run stopped.
 */
class ScanEngine(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val scanner: MediaStoreScanner,
    private val analyzer: PhotoAnalyzer,
    private val placeNamer: PlaceNamer,
    private val notifier: Notifier,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {

    suspend fun run(now: Long = System.currentTimeMillis()) {
        ensureHome(now)
        scanNew(now)
        scanBacklogSlice(now)
        detectEvents(now)
        analyzePending()
        notifyPending(now)
    }

    private suspend fun ensureHome(now: Long) {
        val s = settings.current()
        val state = settings.currentScanState()
        val stale = now - state.homeComputedAt > 30L * DAY
        if (s.homeSetManually || (s.home != null && !stale)) return
        val home = HomeDetector.detectHome(scanner.sampleLocations()) ?: return
        val label = placeNamer.cityName(home.center)
        settings.update { it.copy(home = home.center, homeLabel = label) }
        settings.updateScanState { it.copy(homeComputedAt = now) }
        Log.i(TAG, "Home detected near $label (${home.distinctDays} days)")
    }

    /** New media since the last run. On the very first run: everything from the last 30 days. */
    private suspend fun scanNew(now: Long) {
        val state = settings.currentScanState()
        if (state.forwardAddedSec == 0L) {
            val from = now - 30 * DAY
            scanner.takenBetween(from, now + DAY) { page -> insert(page) }
            settings.updateScanState { it.copy(forwardAddedSec = now / 1000, backlogCursorMs = from) }
            return
        }
        val maxAdded = scanner.addedAfter(state.forwardAddedSec) { page -> insert(page) }
        settings.updateScanState { it.copy(forwardAddedSec = maxAdded) }
    }

    /** Old media, one slice (default: one month) per day, newest first. */
    private suspend fun scanBacklogSlice(now: Long) {
        val state = settings.currentScanState()
        val cursor = state.backlogCursorMs ?: return
        val today = LocalDate.now(zone()).toEpochDay()
        if (state.backlogDone || state.lastBacklogEpochDay == today) return

        val months = settings.current().backlogMonthsPerDay.coerceIn(1, 12).toLong()
        val from = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(cursor), zone()).minusMonths(months).toInstant().toEpochMilli()
        scanner.takenBetween(from, cursor) { page -> insert(page) }
        val oldest = scanner.oldestTakenAt()
        settings.updateScanState {
            it.copy(backlogCursorMs = from, backlogDone = oldest == null || from <= oldest, lastBacklogEpochDay = today)
        }
    }

    private suspend fun insert(page: List<MediaEntity>) = db.media().insertIgnore(page)

    private suspend fun detectEvents(now: Long) {
        val s = settings.current()
        val home = s.home ?: return
        val state = settings.currentScanState()
        val unassigned = db.media().unassigned()
        val detector = EventDetector(EventDetectionConfig(minDistanceFromHomeKm = s.minDistanceKm, minItems = s.minItems))
        val events = detector.detect(
            media = unassigned.map { MediaPoint(it.id, it.takenAt, it.latLon()) },
            home = home,
            now = now,
            unscannedBefore = state.backlogCursorMs.takeUnless { state.backlogDone },
        )
        val byId = unassigned.associateBy { it.id }
        for (e in events) {
            val items = e.mediaIds.mapNotNull(byId::get)
            val place = placeNamer.cityName(e.center)
            val dates = formatDateRange(e.start, e.end)
            val event = EventEntity(
                title = place ?: "Trip $dates",
                placeName = place,
                startAt = e.start,
                endAt = e.end,
                centerLat = e.center.lat,
                centerLon = e.center.lon,
                photoCount = items.count { !it.isVideo },
                videoCount = items.count { it.isVideo },
                totalBytes = items.sumOf { it.sizeBytes },
                videoBytes = items.filter { it.isVideo }.sumOf { it.sizeBytes },
                status = EventStatus.ANALYZING,
                fromBacklog = now - e.end > 14 * DAY,
                createdAt = now,
            )
            db.createEvent(event, e.mediaIds)
        }
    }

    /** Blur + duplicate suggestions for every event that has not been analysed yet. */
    private suspend fun analyzePending() {
        for (event in db.events().withStatus(EventStatus.ANALYZING)) {
            val photos = db.media().forEvent(event.id).filter { !it.isVideo }
            val analyzed = photos.mapNotNull { p ->
                val r = p.sharpness?.let { PhotoAnalyzer.Result(it, p.dHash ?: 0) }
                    ?: analyzer.analyze(Uri.parse(p.uri))?.also { db.media().setAnalysis(p.id, it.sharpness, it.hash) }
                r?.let { AnalyzedPhoto(p.id, p.takenAt, it.hash, it.sharpness) }
            }
            if (analyzed.isNotEmpty()) {
                val median = analyzed.map { it.sharpness }.sorted()[analyzed.size / 2]
                val duplicates = DuplicateFinder.findGroups(analyzed).flatMap { it.duplicates }.toSet()
                for (a in analyzed) {
                    val suggestion = when {
                        a.id in duplicates -> Suggestion.DUPLICATE
                        BlurDetector.isBlurry(a.sharpness, median) -> Suggestion.BLURRY
                        else -> null
                    }
                    db.media().setSuggestion(a.id, suggestion)
                }
            }
            db.events().setStatus(event.id, EventStatus.NEEDS_REVIEW)
        }
    }

    /**
     * Events from a trip that just ended are always announced. Events found in old media
     * are announced at most N per day (default 2), so scanning years of photos does not
     * flood the user; the rest wait in the app's list.
     */
    private suspend fun notifyPending(now: Long) {
        val s = settings.current()
        val today = LocalDate.now(zone()).toEpochDay()
        val state = settings.currentScanState()
        var sentToday = if (state.backlogNotifEpochDay == today) state.backlogNotifCount else 0

        for (event in db.events().withStatus(EventStatus.NEEDS_REVIEW).filter { it.notifiedAt == null }.sortedBy { it.fromBacklog }) {
            if (event.fromBacklog && sentToday >= s.maxBacklogNotificationsPerDay) continue
            if (notifier.notifyEvent(event)) {
                db.events().setNotified(event.id, now)
                if (event.fromBacklog) sentToday++
            }
        }
        settings.updateScanState { it.copy(backlogNotifEpochDay = today, backlogNotifCount = sentToday) }
    }

    private fun MediaEntity.latLon(): LatLon? =
        if (latitude != null && longitude != null) LatLon(latitude, longitude) else null

    companion object {
        private const val TAG = "ScanEngine"
        private const val DAY = 24 * 60 * 60 * 1000L
    }
}
