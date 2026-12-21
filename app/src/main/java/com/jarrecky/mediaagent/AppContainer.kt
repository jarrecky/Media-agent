package com.jarrecky.mediaagent

import android.content.Context
import com.jarrecky.mediaagent.data.db.AppDatabase
import com.jarrecky.mediaagent.data.settings.SettingsRepository
import com.jarrecky.mediaagent.platform.MediaActions
import com.jarrecky.mediaagent.platform.MediaStoreScanner
import com.jarrecky.mediaagent.platform.PhotoAnalyzer
import com.jarrecky.mediaagent.platform.PlaceNamer
import com.jarrecky.mediaagent.platform.InPlaceEditor
import com.jarrecky.mediaagent.platform.RecycleBin
import com.jarrecky.mediaagent.platform.StorageAnalyzer
import com.jarrecky.mediaagent.platform.AppInventory
import com.jarrecky.mediaagent.platform.LeftoverScanner
import com.jarrecky.mediaagent.platform.DuplicateFileScanner
import com.jarrecky.mediaagent.platform.MotionPhotoReader
import com.jarrecky.mediaagent.platform.ProtectionChecker
import com.jarrecky.mediaagent.platform.VideoCompressor
import com.jarrecky.mediaagent.platform.ai.AiAnalyzer
import com.jarrecky.mediaagent.platform.ai.ModelManager
import com.jarrecky.mediaagent.platform.ai.VideoFingerprinter
import com.jarrecky.mediaagent.work.Notifier
import com.jarrecky.mediaagent.work.CleanupSources
import com.jarrecky.mediaagent.work.ScanEngine
import com.jarrecky.mediaagent.platform.CodeDetector
import com.jarrecky.mediaagent.work.WorkScheduler

/** Hand-rolled dependency container; the app is small enough not to need Hilt. */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val db = AppDatabase.build(app)
    val settings = SettingsRepository(app)
    val scanner = MediaStoreScanner(app)
    val actions = MediaActions(app)
    val compressor = VideoCompressor(app)
    val notifier = Notifier(app)
    val placeNamer = PlaceNamer(app)
    val models = ModelManager(app)
    val protection = ProtectionChecker(app, settings, db)
    val inPlace = InPlaceEditor(app)
    val slimBatch by lazy { com.jarrecky.mediaagent.platform.SlimBatch(this, app) }
    val recycleBin = RecycleBin(app)
    val storage = StorageAnalyzer(app)
    val apps = AppInventory(app)
    val leftovers = LeftoverScanner(app, protection)
    val duplicateFiles = DuplicateFileScanner(protection)
    val cleanup = CleanupSources(db, settings, protection, com.jarrecky.mediaagent.platform.MediaContentHasher(app.contentResolver))
    val photoAnalyzer = PhotoAnalyzer(app)
    val fingerprinter = VideoFingerprinter(app, models, photoAnalyzer)
    val scanEngine = ScanEngine(
        db, settings, scanner, photoAnalyzer, placeNamer, notifier, models,
        aiFactory = { AiAnalyzer(app, models) },
        queueCompression = { WorkScheduler.queueCompression(app, settings.current().compressOnlyWhenIdle) },
        queueAutoSlim = { rule ->
            val s = settings.current()
            val auto = when (rule) {
                com.jarrecky.mediaagent.domain.cleanup.CleanupRule.MOTION_PHOTOS -> s.motionAuto
                com.jarrecky.mediaagent.domain.cleanup.CleanupRule.OLD_PHOTOS -> s.photosAuto
                else -> false
            }
            if (auto && com.jarrecky.mediaagent.platform.AdvancedAccess.hasAllFiles()) {
                if (cleanup.suggested(rule).first > 0) WorkScheduler.queueInPlaceSlim(app, s.compressOnlyWhenIdle)
                true
            } else {
                false
            }
        },
        setDateTaken = actions::setDateTaken,
        protection = protection,
        cleanup = cleanup,
        codes = CodeDetector(),
        motion = MotionPhotoReader(app),
        inPlace = inPlace,
        recycleBin = recycleBin,
    )
}
