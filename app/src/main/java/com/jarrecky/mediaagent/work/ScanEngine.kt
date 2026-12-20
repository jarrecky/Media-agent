package com.jarrecky.mediaagent.work

import android.net.Uri
import android.util.Log
import com.jarrecky.mediaagent.data.db.AppDatabase
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.data.db.loadForMatching
import com.jarrecky.mediaagent.domain.ai.VideoCategoryMatcher
import com.jarrecky.mediaagent.domain.compression.AgeRule
import com.jarrecky.mediaagent.platform.ai.AiModel
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.data.db.EventStatus
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.Suggestion
import com.jarrecky.mediaagent.data.settings.ScanState
import com.jarrecky.mediaagent.data.settings.SettingsRepository
import com.jarrecky.mediaagent.domain.EventDetectionConfig
import com.jarrecky.mediaagent.domain.EventDetector
import com.jarrecky.mediaagent.domain.HomeDetector
import com.jarrecky.mediaagent.domain.LatLon
import com.jarrecky.mediaagent.domain.MediaPoint
import com.jarrecky.mediaagent.domain.ai.Vectors
import com.jarrecky.mediaagent.domain.analysis.PhotoFeatures
import com.jarrecky.mediaagent.domain.analysis.SuggestionEngine
import com.jarrecky.mediaagent.platform.MediaStoreScanner
import com.jarrecky.mediaagent.platform.PhotoAnalyzer
import com.jarrecky.mediaagent.platform.PlaceNamer
import com.jarrecky.mediaagent.platform.ProtectionChecker
import com.jarrecky.mediaagent.platform.CodeDetector
import com.jarrecky.mediaagent.platform.InPlaceEditor
import com.jarrecky.mediaagent.platform.RecycleBin
import com.jarrecky.mediaagent.platform.MotionPhotoReader
import com.jarrecky.mediaagent.domain.cleanup.CleanupRule
import com.jarrecky.mediaagent.platform.ai.AiAnalyzer
import com.jarrecky.mediaagent.platform.ai.ModelManager
import com.jarrecky.mediaagent.ui.formatDateRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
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
    private val models: ModelManager,
    private val aiFactory: () -> AiAnalyzer,
    /** Starts the compression worker after new videos were queued. */
    private val queueCompression: suspend () -> Unit,
    /**
     * Queues background slimming for a rule when the user allows it (and the app has "All files
     * access"); returns false when the user should be asked to review instead.
     */
    private val queueAutoSlim: suspend (CleanupRule) -> Boolean = { false },
    /** Sets "date taken" on a file this app created. */
    private val setDateTaken: (Uri, Long) -> Boolean = { _, _ -> false },
    private val protection: ProtectionChecker? = null,
    private val cleanup: CleanupSources? = null,
    private val codes: CodeDetector? = null,
    private val motion: MotionPhotoReader? = null,
    private val inPlace: InPlaceEditor? = null,
    private val recycleBin: RecycleBin? = null,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {

    /**
     * @param budgetMs time this pass may spend analysing photos. Returns false when analysis
     *   did not finish; the caller schedules another pass to continue.
     */
    suspend fun run(
        now: Long = System.currentTimeMillis(),
        budgetMs: Long = 7 * 60_000,
        onProgress: suspend (ScanProgress) -> Unit = {},
    ): Boolean {
        // Two overlapping scans would both turn the same new photos into an event. Only one
        // runs; a scan that starts meanwhile has nothing left to do.
        if (!runLock.tryLock()) return true
        try {
            return runLocked(now, budgetMs, onProgress)
        } finally {
            runLock.unlock()
        }
    }

    /** Developer reset: forgets everything the scans found. Waits for a running scan to stop first. */
    suspend fun clearScanData() = runLock.withLock {
        // Categories are the user's own setup, not scan data: keep them.
        val categories = db.categories().all()
        val examples = db.categories().allExamples()
        withContext(Dispatchers.IO) { db.clearAllTables() }
        categories.forEach { db.categories().insert(it) }
        db.categories().insertExamples(examples)
        settings.updateScanState { ScanState() }
        notifier.cancelAll()
    }

    private suspend fun runLocked(now: Long, budgetMs: Long, onProgress: suspend (ScanProgress) -> Unit): Boolean {
        report = onProgress
        found = 0
        removeEmptyEvents()
        renamePendingEventsOnce()
        repairCompressedDatesOnce()
        val deadline = System.currentTimeMillis() + budgetMs
        report(ScanProgress(ScanPhase.HOME))
        ensureHome(now)
        report(ScanProgress(ScanPhase.NEW_MEDIA))
        scanNew(now)
        scanBacklogSlice(now)
        report(ScanProgress(ScanPhase.EVENTS))
        detectEvents(now)
        val analysed = analyzePending(deadline)
        val oldVideosDone = analysed && applyAgeRule(now, deadline)
        val screenshotsDone = oldVideosDone && prepareScreenshots(now, deadline)
        val temporaryDone = screenshotsDone && prepareTemporary(now, deadline)
        val duplicatesDone = temporaryDone && prepareDuplicates(now, deadline)
        val motionDone = duplicatesDone && prepareMotionPhotos(now, deadline)
        notifyOldPhotos(now)
        inPlace?.deleteOldBackups(now)
        recycleBin?.purge(now)
        val finished = analysed && oldVideosDone && screenshotsDone && temporaryDone && duplicatesDone && motionDone
        report(ScanProgress(ScanPhase.FINISHING))
        notifyPending(now)
        return finished
    }

    /**
     * Events found before place naming looked at all photos (not just their average location)
     * may carry a small village's name. Rename the ones still waiting for review, once.
     */
    private suspend fun renamePendingEventsOnce() {
        if (settings.currentScanState().placeNamesVersion >= PLACE_NAMES_VERSION) return
        val pending = db.events().withStatus(EventStatus.NEEDS_REVIEW) + db.events().withStatus(EventStatus.ANALYZING)
        for (e in pending) {
            val points = db.media().forEvent(e.id).mapNotNull { it.latLon() }
            val place = placeNamer.placeName(points) ?: continue
            if (place != e.placeName) {
                db.events().update(e.copy(placeName = place, title = place))
            }
        }
        settings.updateScanState { it.copy(placeNamesVersion = PLACE_NAMES_VERSION) }
    }

    /**
     * Copies compressed before the original's date was written into them may show up in
     * galleries on the day they were compressed. Put the original's date back, once.
     * (Their GPS can't be added without re-encoding; it was never in those files.)
     */
    private suspend fun repairCompressedDatesOnce() {
        if (settings.currentScanState().compressedDatesRepaired) return
        for (copy in db.media().generatedVideos()) {
            if (copy.takenAt > 0) setDateTaken(Uri.parse(copy.uri), copy.takenAt)
        }
        settings.updateScanState { it.copy(compressedDatesRepaired = true) }
    }

    private suspend fun removeEmptyEvents() {
        val empty = db.events().emptyEventIds()
        if (empty.isEmpty()) return
        db.events().delete(empty)
        empty.forEach(notifier::cancelEvent)
    }

    private var report: suspend (ScanProgress) -> Unit = {}
    private var found = 0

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
        report(ScanProgress(ScanPhase.OLDER_MEDIA, done = found))
        scanner.takenBetween(from, cursor) { page -> insert(page, ScanPhase.OLDER_MEDIA) }
        val oldest = scanner.oldestTakenAt()
        settings.updateScanState {
            it.copy(backlogCursorMs = from, backlogDone = oldest == null || from <= oldest, lastBacklogEpochDay = today)
        }
    }

    private suspend fun insert(page: List<MediaEntity>, phase: ScanPhase = ScanPhase.NEW_MEDIA) {
        db.media().insertIgnore(page)
        found += page.size
        report(ScanProgress(phase, done = found))
    }

    private suspend fun detectEvents(now: Long) {
        val s = settings.current()
        val home = s.home ?: return
        val state = settings.currentScanState()
        val unassigned = db.media().unassigned()
        val detector = EventDetector(
            EventDetectionConfig(
                minDistanceFromHomeKm = s.minDistanceKm,
                minItems = s.minItems,
                ignoredPlaces = s.ignoredPlaces.map { it.center to it.radiusKm },
            ),
        )
        val events = detector.detect(
            media = unassigned.map { MediaPoint(it.id, it.takenAt, it.latLon()) },
            home = home,
            now = now,
            unscannedBefore = state.backlogCursorMs.takeUnless { state.backlogDone },
        )
        val byId = unassigned.associateBy { it.id }
        for (e in events) {
            val items = e.mediaIds.mapNotNull(byId::get)
            val place = placeNamer.placeName(items.mapNotNull { it.latLon() })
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

    /**
     * Analyses new events (then marks them ready for review) and, once the AI models are
     * downloaded, re-analyses events still waiting for review so their suggestions improve.
     */
    private suspend fun analyzePending(deadline: Long): Boolean {
        val useAi = settings.current().aiEnabled && models.anyReady()
        val upgrade = if (useAi) db.events().withStatus(EventStatus.NEEDS_REVIEW) else emptyList()
        val events = db.events().withStatus(EventStatus.ANALYZING) + upgrade
        if (events.isEmpty()) return true

        val ai = if (useAi) aiFactory() else null
        try {
            fun needsBasic(m: MediaEntity) = !m.isVideo && m.sharpness == null
            fun needsAi(m: MediaEntity) = ai != null && ai.available && !m.aiAnalyzed
            val work = events.map { e -> e to db.media().forEvent(e.id).filter { !it.generated } }
            val total = work.sumOf { (_, media) -> media.count { needsBasic(it) || needsAi(it) } }
            var done = 0
            report(ScanProgress(ScanPhase.ANALYZING, 0, total))
            for ((event, media) in work) {
                for (m in media) {
                    if (!needsBasic(m) && !needsAi(m)) continue
                    if (System.currentTimeMillis() > deadline) return false
                    analyzeOne(m, ai.takeIf { needsAi(m) })
                    done++
                    report(ScanProgress(ScanPhase.ANALYZING, done, total))
                }
                applySuggestions(event.id)
                if (event.status == EventStatus.ANALYZING) db.events().setStatus(event.id, EventStatus.NEEDS_REVIEW)
            }
        } finally {
            ai?.close()
        }
        return true
    }

    private suspend fun analyzeOne(m: MediaEntity, ai: AiAnalyzer?) {
        val uri = Uri.parse(m.uri)
        val nameKind = if (m.displayName.startsWith("Screenshot", ignoreCase = true)) "SCREENSHOT" else null
        if (m.isVideo) {
            if (ai == null) return
            val frames = analyzer.videoFrames(uri, m.durationMs)
            val fingerprint = ai.videoFingerprint(frames)
            frames.forEach { it.recycle() }
            db.media().setAi(m.id, null, null, null, null, fingerprint?.let(Vectors::toBytes), complete = ai.complete)
            return
        }
        val bitmap = analyzer.loadThumbnail(uri) ?: return
        try {
            if (m.sharpness == null) analyzer.analyze(bitmap).let { db.media().setAnalysis(m.id, it.sharpness, it.hash) }
            if (ai != null) {
                val r = ai.analyzePhoto(bitmap)
                db.media().setAi(m.id, r.embedding, nameKind ?: r.contentKind, r.blurry, r.eyesClosed, null, complete = ai.complete)
            } else if (nameKind != null) {
                db.media().setAi(m.id, null, nameKind, null, null, null, complete = false)
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * "Compress videos older than N months": queues every old video in the library that isn't part
     * of an event the user reviews, at its category's level or else the rule's level. The originals
     * stay until the user confirms on the compressed videos screen.
     */
    private suspend fun applyAgeRule(now: Long, deadline: Long): Boolean {
        val s = settings.current()
        if (!s.ageRuleEnabled) return true
        val rule = AgeRule(s.ageRuleMonths, s.ageRuleAction)
        val categories = db.categories().loadForMatching()
        val canFingerprint = s.aiEnabled && models.isReady(AiModel.SIGLIP_VISION)
        // With categories defined, a video can only be decided once it can be compared with them.
        if (categories.isNotEmpty() && !canFingerprint) return true

        // One batch per day: at most N videos are queued, then one notification for them.
        val today = LocalDate.now(zone()).toEpochDay()
        var room = s.ageRuleBatchSize - db.compression().countInBatch(today)
        if (room <= 0) return true
        val allCandidates = db.media().ageRuleCandidates(rule.cutoff(now, zone()))
        // Protected videos are never compressed automatically. They're marked as decided; changing
        // the protection settings makes the rule look at them again.
        val protectedIds = protection?.protectedIds(allCandidates).orEmpty()
        protectedIds.forEach { db.media().markRuleChecked(it) }
        val candidates = allCandidates.filter { it.id !in protectedIds }
        if (candidates.isEmpty()) return true
        val ai = if (categories.isNotEmpty()) aiFactory() else null
        var queued = 0
        try {
            val batch = room
            report(ScanProgress(ScanPhase.OLD_VIDEOS, 0, batch))
            candidates.forEachIndexed { i, m ->
                if (room <= 0) return true
                if (System.currentTimeMillis() > deadline) return false
                val fingerprint: FloatArray? = if (ai == null) null else videoFingerprint(m, ai)
                val categoryAction = fingerprint?.let { VideoCategoryMatcher.match(it, categories)?.category?.action }
                val level = rule.decide(m.takenAt, now, zone(), categoryAction)?.level
                if (level != null) {
                    db.compression().upsert(
                        listOf(
                            CompressionTaskEntity(
                                mediaId = m.id, eventId = m.eventId ?: CompressionTaskEntity.NO_EVENT, sourceUri = m.uri,
                                displayName = m.displayName, level = level.name, status = TaskStatus.QUEUED,
                                originalBytes = m.sizeBytes, updatedAt = now,
                                source = CompressionTaskEntity.SOURCE_AGE_RULE, batchDay = today,
                            ),
                        ),
                    )
                    queued++
                    room--
                }
                db.media().markRuleChecked(m.id)
                report(ScanProgress(ScanPhase.OLD_VIDEOS, batch - room, batch))
            }
        } finally {
            ai?.close()
            if (queued > 0) queueCompression()
        }
        return true
    }

    /** The stored fingerprint, or a freshly computed one (then stored for next time). */
    private suspend fun videoFingerprint(m: MediaEntity, ai: AiAnalyzer): FloatArray? {
        m.videoEmbedding?.let { return Vectors.fromBytes(it) }
        val frames = analyzer.videoFrames(Uri.parse(m.uri), m.durationMs)
        val fingerprint = ai.videoFingerprint(frames)
        frames.forEach { it.recycle() }
        fingerprint?.let { db.media().setVideoEmbedding(m.id, Vectors.toBytes(it)) }
        return fingerprint
    }

    /**
     * Looks for QR codes and barcodes in old screenshots (those are set aside), then, at most
     * once a week, tells the user how many old screenshots are waiting.
     */
    private suspend fun prepareScreenshots(now: Long, deadline: Long): Boolean {
        val s = settings.current()
        val sources = cleanup ?: return true
        if (!s.screenshotsEnabled) return true
        val unchecked = db.media().screenshotCandidates(now - s.screenshotDays * DAY).filter { it.hasCode == null }
        for (m in unchecked) {
            if (System.currentTimeMillis() > deadline) return false
            val bitmap = analyzer.loadThumbnail(Uri.parse(m.uri)) ?: continue
            try {
                db.media().setHasCode(m.id, codes?.hasCode(bitmap) ?: false)
            } finally {
                bitmap.recycle()
            }
        }
        val state = settings.currentScanState()
        if (now - state.screenshotsNotifiedAt >= 7 * DAY) {
            val (count, bytes) = sources.suggested(CleanupRule.SCREENSHOTS, now)
            if (count > 0 && notifier.notifyCleanup(CleanupRule.SCREENSHOTS, count, bytes)) {
                settings.updateScanState { it.copy(screenshotsNotifiedAt = now) }
            }
        }
        return true
    }

    /**
     * Checks recent photos (last 90 days) for "taken only for a moment" with SigLIP, then, at
     * most once a day, tells the user about temporary photos whose time is up.
     */
    private suspend fun prepareTemporary(now: Long, deadline: Long): Boolean {
        val s = settings.current()
        val sources = cleanup ?: return true
        if (!s.temporaryEnabled) return true
        if (s.aiEnabled && models.isReady(AiModel.SIGLIP_VISION)) {
            val unchecked = db.media().temporaryUnchecked(now - 90 * DAY)
            if (unchecked.isNotEmpty()) {
                val ai = aiFactory()
                try {
                    for (m in unchecked) {
                        if (System.currentTimeMillis() > deadline) return false
                        val bitmap = analyzer.loadThumbnail(Uri.parse(m.uri)) ?: continue
                        try {
                            val p = ai.temporaryProbability(bitmap) ?: continue
                            db.media().setTemporary(m.id, p >= TEMPORARY_THRESHOLD)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                } finally {
                    ai.close()
                }
            }
        }
        val state = settings.currentScanState()
        if (now - state.temporaryNotifiedAt >= DAY) {
            val (count, bytes) = sources.suggested(CleanupRule.TEMPORARY, now)
            if (count > 0 && notifier.notifyCleanup(CleanupRule.TEMPORARY, count, bytes)) {
                settings.updateScanState { it.copy(temporaryNotifiedAt = now) }
            }
        }
        return true
    }

    /**
     * Gives every photo in the library a sharpness score and perceptual hash (a share per pass,
     * newest first), then, at most once a week, tells the user about duplicates.
     */
    private suspend fun prepareDuplicates(now: Long, deadline: Long): Boolean {
        val sources = cleanup ?: return true
        if (!settings.current().duplicatesEnabled) return true
        while (true) {
            val batch = db.media().unanalysedPhotos(200)
            if (batch.isEmpty()) break
            for (m in batch) {
                if (System.currentTimeMillis() > deadline) return false
                val bitmap = analyzer.loadThumbnail(Uri.parse(m.uri), maxSide = 512)
                if (bitmap == null) {
                    db.media().setAnalysis(m.id, 0.0, null) // unreadable: don't try again every pass
                    continue
                }
                try {
                    analyzer.analyze(bitmap).let { db.media().setAnalysis(m.id, it.sharpness, it.hash) }
                } finally {
                    bitmap.recycle()
                }
            }
        }
        val state = settings.currentScanState()
        if (now - state.duplicatesNotifiedAt >= 7 * DAY) {
            val (count, bytes) = sources.suggested(CleanupRule.DUPLICATES, now)
            if (count > 0 && notifier.notifyCleanup(CleanupRule.DUPLICATES, count, bytes)) {
                settings.updateScanState { it.copy(duplicatesNotifiedAt = now) }
            }
        }
        return true
    }

    /** Finds motion photos (reading only the start and end of each JPEG), then notifies weekly. */
    private suspend fun prepareMotionPhotos(now: Long, deadline: Long): Boolean {
        val sources = cleanup ?: return true
        val reader = motion ?: return true
        val s = settings.current()
        // The old-photos rule also needs to know which photos are motion photos (it leaves them out).
        if (!s.motionEnabled && !s.photosEnabled) return true
        while (true) {
            val batch = db.media().motionUnchecked(200)
            if (batch.isEmpty()) break
            for (m in batch) {
                if (System.currentTimeMillis() > deadline) return false
                val bytes = reader.videoBytes(Uri.parse(m.uri))
                db.media().setMotion(m.id, bytes != null, bytes)
            }
        }
        val state = settings.currentScanState()
        if (s.motionEnabled && queueAutoSlim(CleanupRule.MOTION_PHOTOS)) return true
        if (s.motionEnabled && now - state.motionNotifiedAt >= 7 * DAY) {
            val (count, bytes) = sources.suggested(CleanupRule.MOTION_PHOTOS, now)
            if (count > 0 && notifier.notifyCleanup(CleanupRule.MOTION_PHOTOS, count, bytes)) {
                settings.updateScanState { it.copy(motionNotifiedAt = now) }
            }
        }
        return true
    }

    /** Old photos need no preparation (estimates are computed on the screen); just notify weekly. */
    private suspend fun notifyOldPhotos(now: Long) {
        val sources = cleanup ?: return
        if (!settings.current().photosEnabled) return
        if (queueAutoSlim(CleanupRule.OLD_PHOTOS)) return
        if (now - settings.currentScanState().photosNotifiedAt < 7 * DAY) return
        val (count, bytes) = sources.suggested(CleanupRule.OLD_PHOTOS, now)
        if (count > 0 && notifier.notifyCleanup(CleanupRule.OLD_PHOTOS, count, bytes)) {
            settings.updateScanState { it.copy(photosNotifiedAt = now) }
        }
    }

    private suspend fun applySuggestions(eventId: Long) {
        val photos = db.media().forEvent(eventId).filter { !it.isVideo && !it.generated && it.sharpness != null }
        val issues = SuggestionEngine.suggest(
            photos.map {
                PhotoFeatures(it.id, it.takenAt, it.sharpness!!, it.dHash ?: 0, it.embedding, it.aiBlurry, it.eyesClosed)
            },
        )
        for (p in photos) db.media().setSuggestion(p.id, issues[p.id]?.let { Suggestion.valueOf(it.name) })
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
        /** One per process: every scan job runs in the app's single process. */
        private val runLock = Mutex()
        /** Bump to rename pending events after a change in how places are named. */
        private const val PLACE_NAMES_VERSION = 3
        private const val DAY = 24 * 60 * 60 * 1000L
        /** Measured on test images: temporary-looking photos 0.86–1.0, ordinary photos ≤ 0.44. */
        private const val TEMPORARY_THRESHOLD = 0.8f
    }
}

enum class ScanPhase { HOME, NEW_MEDIA, OLDER_MEDIA, EVENTS, ANALYZING, OLD_VIDEOS, FINISHING }

/** [total] is 0 when the amount of work isn't known in advance. */
data class ScanProgress(val phase: ScanPhase, val done: Int = 0, val total: Int = 0)
