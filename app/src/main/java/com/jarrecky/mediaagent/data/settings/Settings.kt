package com.jarrecky.mediaagent.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jarrecky.mediaagent.domain.LatLon
import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.domain.compression.PhotoLevel
import com.jarrecky.mediaagent.domain.cleanup.CleanupSchedule
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** What the user configured once; the defaults pre-fill every event review. */
data class UserSettings(
    val onboardingDone: Boolean = false,
    val home: LatLon? = null,
    val homeLabel: String? = null,
    val homeSetManually: Boolean = false,
    val minDistanceKm: Double = 1.5,
    val minItems: Int = 3,
    val defaultCreateAlbum: Boolean = true,
    val albumBaseFolder: String = "Pictures",
    val defaultRemoveBlurry: Boolean = true,
    val defaultRemoveDuplicates: Boolean = true,
    val defaultVideoAction: VideoAction = VideoAction.COMPRESS_MEDIUM,
    val compressOnlyWhenIdle: Boolean = true,
    val backlogMonthsPerDay: Int = 1,
    val maxBacklogNotificationsPerDay: Int = 2,
    /** Download and use the on-device AI models. */
    val aiEnabled: Boolean = true,
    /** Pre-select screenshots and photos of documents to stay out of albums. */
    val leaveOutScreenshots: Boolean = true,
    /** Places the user asked never to suggest as events/albums. */
    val ignoredPlaces: List<IgnoredPlace> = emptyList(),
    /** Automatically compress videos older than [ageRuleMonths] that match none of the user's categories. */
    val ageRuleEnabled: Boolean = false,
    val ageRuleMonths: Int = 15,
    val ageRuleAction: VideoAction = VideoAction.COMPRESS_MEDIUM,
    /** How many old videos the rule queues per day (one batch, one notification). */
    val ageRuleBatchSize: Int = 10,
    /** Protected files are never suggested or changed by automatic rules. */
    val protectFavorites: Boolean = true,
    /** Folders (relative paths such as "Pictures/Family/") whose files are protected. */
    val protectedFolders: List<String> = emptyList(),
    /** Video categories whose matching videos are protected. */
    val protectedCategoryIds: Set<Long> = emptySet(),
    /** Suggest removing screenshots older than [screenshotDays]. */
    val screenshotsEnabled: Boolean = true,
    val screenshotDays: Int = 30,
    /** Suggest removing temporary photos [temporaryDays] after they were taken or marked. */
    val temporaryEnabled: Boolean = true,
    val temporaryDays: Int = 7,
    /** Suggest removing copies of the same picture anywhere in the library. */
    val duplicatesEnabled: Boolean = true,
    /** Suggest removing the video part of motion photos older than [motionMonths]. */
    val motionEnabled: Boolean = true,
    val motionMonths: Int = 3,
    /** With "All files access": remove the video in the background while charging, no review needed. */
    val motionAuto: Boolean = true,
    /** Recompress old photos in place. Off by default: unlike the other rules it lowers quality. */
    val photosEnabled: Boolean = false,
    val photoMonths: Int = 24,
    val photoLevel: PhotoLevel = PhotoLevel.MEDIUM,
    /** With "All files access": recompress in the background while charging. Off: it lowers quality. */
    val photosAuto: Boolean = false,
    /** Cleanups that run on their own (off by default). */
    val schedule: CleanupSchedule = CleanupSchedule(),
)

@Serializable
data class IgnoredPlace(val id: String, val lat: Double, val lon: Double, val radiusKm: Double, val label: String) {
    val center get() = LatLon(lat, lon)
}

/** Background bookkeeping, not shown to the user. */
data class ScanState(
    /** Highest MediaStore DATE_ADDED (seconds) already scanned going forward. */
    val forwardAddedSec: Long = 0,
    /** Backlog has been scanned for everything taken at or after this time (ms). */
    val backlogCursorMs: Long? = null,
    val backlogDone: Boolean = false,
    val lastBacklogEpochDay: Long = -1,
    val backlogNotifEpochDay: Long = -1,
    val backlogNotifCount: Int = 0,
    val homeComputedAt: Long = 0,
    val placeNamesVersion: Int = 0,
    /** Compressed copies made before dates were kept have had their "date taken" fixed. */
    val compressedDatesRepaired: Boolean = false,
    /** Last "screenshots to review" notification. */
    val screenshotsNotifiedAt: Long = 0,
    val temporaryNotifiedAt: Long = 0,
    val duplicatesNotifiedAt: Long = 0,
    val motionNotifiedAt: Long = 0,
    val photosNotifiedAt: Long = 0,
    val lastAutoCleanupAt: Long = 0,
)

class SettingsRepository(private val context: Context) {

    private object K {
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val homeLat = doublePreferencesKey("home_lat")
        val homeLon = doublePreferencesKey("home_lon")
        val homeLabel = stringPreferencesKey("home_label")
        val homeManual = booleanPreferencesKey("home_manual")
        val minDistanceKm = doublePreferencesKey("min_distance_km")
        val minItems = intPreferencesKey("min_items")
        val createAlbum = booleanPreferencesKey("create_album")
        val albumBase = stringPreferencesKey("album_base")
        val removeBlurry = booleanPreferencesKey("remove_blurry")
        val removeDuplicates = booleanPreferencesKey("remove_duplicates")
        val videoAction = stringPreferencesKey("video_action")
        val onlyIdle = booleanPreferencesKey("only_idle")
        val backlogMonths = intPreferencesKey("backlog_months_per_day")
        val backlogNotifMax = intPreferencesKey("backlog_notif_max")
        val aiEnabled = booleanPreferencesKey("ai_enabled")
        val leaveOutScreenshots = booleanPreferencesKey("leave_out_screenshots")
        val ignoredPlaces = stringPreferencesKey("ignored_places")
        val ageRuleEnabled = booleanPreferencesKey("age_rule_enabled")
        val ageRuleMonths = intPreferencesKey("age_rule_months")
        val ageRuleAction = stringPreferencesKey("age_rule_action")
        val ageRuleBatch = intPreferencesKey("age_rule_batch")
        val protectFavorites = booleanPreferencesKey("protect_favorites")
        val protectedFolders = stringSetPreferencesKey("protected_folders")
        val protectedCategories = stringSetPreferencesKey("protected_categories")
        val screenshotsEnabled = booleanPreferencesKey("screenshots_enabled")
        val screenshotDays = intPreferencesKey("screenshot_days")
        val temporaryEnabled = booleanPreferencesKey("temporary_enabled")
        val temporaryDays = intPreferencesKey("temporary_days")
        val temporaryNotifiedAt = longPreferencesKey("scan_temporary_notified_at")
        val duplicatesEnabled = booleanPreferencesKey("duplicates_enabled")
        val duplicatesNotifiedAt = longPreferencesKey("scan_duplicates_notified_at")
        val motionEnabled = booleanPreferencesKey("motion_enabled")
        val motionMonths = intPreferencesKey("motion_months")
        val motionAuto = booleanPreferencesKey("motion_auto")
        val photosAuto = booleanPreferencesKey("photos_auto")
        val motionNotifiedAt = longPreferencesKey("scan_motion_notified_at")
        val photosEnabled = booleanPreferencesKey("photos_enabled")
        val photoMonths = intPreferencesKey("photo_months")
        val photoLevel = stringPreferencesKey("photo_level")
        val photosNotifiedAt = longPreferencesKey("scan_photos_notified_at")
        val schedule = stringPreferencesKey("cleanup_schedule")
        val lastAutoCleanupAt = longPreferencesKey("scan_last_auto_cleanup_at")
        val screenshotsNotifiedAt = longPreferencesKey("scan_screenshots_notified_at")

        val forwardAdded = longPreferencesKey("scan_forward_added")
        val backlogCursor = longPreferencesKey("scan_backlog_cursor")
        val backlogDone = booleanPreferencesKey("scan_backlog_done")
        val lastBacklogDay = longPreferencesKey("scan_last_backlog_day")
        val notifDay = longPreferencesKey("scan_notif_day")
        val notifCount = intPreferencesKey("scan_notif_count")
        val homeComputedAt = longPreferencesKey("scan_home_computed_at")
        val placeNamesVersion = intPreferencesKey("scan_place_names_version")
        val compressedDatesRepaired = booleanPreferencesKey("scan_compressed_dates_repaired")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map(::settingsFrom)

    val scanState: Flow<ScanState> = context.dataStore.data.map { p ->
        ScanState(
            forwardAddedSec = p[K.forwardAdded] ?: 0,
            backlogCursorMs = p[K.backlogCursor],
            backlogDone = p[K.backlogDone] ?: false,
            lastBacklogEpochDay = p[K.lastBacklogDay] ?: -1,
            backlogNotifEpochDay = p[K.notifDay] ?: -1,
            backlogNotifCount = p[K.notifCount] ?: 0,
            homeComputedAt = p[K.homeComputedAt] ?: 0,
            placeNamesVersion = p[K.placeNamesVersion] ?: 0,
            compressedDatesRepaired = p[K.compressedDatesRepaired] ?: false,
            screenshotsNotifiedAt = p[K.screenshotsNotifiedAt] ?: 0,
            temporaryNotifiedAt = p[K.temporaryNotifiedAt] ?: 0,
            duplicatesNotifiedAt = p[K.duplicatesNotifiedAt] ?: 0,
            motionNotifiedAt = p[K.motionNotifiedAt] ?: 0,
            photosNotifiedAt = p[K.photosNotifiedAt] ?: 0,
            lastAutoCleanupAt = p[K.lastAutoCleanupAt] ?: 0,
        )
    }

    suspend fun current(): UserSettings = settings.first()
    suspend fun currentScanState(): ScanState = scanState.first()

    suspend fun update(transform: (UserSettings) -> UserSettings) {
        context.dataStore.edit { p ->
            val s = transform(settingsFrom(p))
            p[K.onboardingDone] = s.onboardingDone
            if (s.home != null) { p[K.homeLat] = s.home.lat; p[K.homeLon] = s.home.lon } else { p.remove(K.homeLat); p.remove(K.homeLon) }
            if (s.homeLabel != null) p[K.homeLabel] = s.homeLabel else p.remove(K.homeLabel)
            p[K.homeManual] = s.homeSetManually
            p[K.minDistanceKm] = s.minDistanceKm
            p[K.minItems] = s.minItems
            p[K.createAlbum] = s.defaultCreateAlbum
            p[K.albumBase] = s.albumBaseFolder
            p[K.removeBlurry] = s.defaultRemoveBlurry
            p[K.removeDuplicates] = s.defaultRemoveDuplicates
            p[K.videoAction] = s.defaultVideoAction.name
            p[K.onlyIdle] = s.compressOnlyWhenIdle
            p[K.backlogMonths] = s.backlogMonthsPerDay
            p[K.backlogNotifMax] = s.maxBacklogNotificationsPerDay
            p[K.aiEnabled] = s.aiEnabled
            p[K.leaveOutScreenshots] = s.leaveOutScreenshots
            p[K.ignoredPlaces] = json.encodeToString(ListSerializer(IgnoredPlace.serializer()), s.ignoredPlaces)
            p[K.ageRuleEnabled] = s.ageRuleEnabled
            p[K.ageRuleMonths] = s.ageRuleMonths
            p[K.ageRuleAction] = s.ageRuleAction.name
            p[K.ageRuleBatch] = s.ageRuleBatchSize
            p[K.protectFavorites] = s.protectFavorites
            p[K.protectedFolders] = s.protectedFolders.toSet()
            p[K.protectedCategories] = s.protectedCategoryIds.map { it.toString() }.toSet()
            p[K.screenshotsEnabled] = s.screenshotsEnabled
            p[K.screenshotDays] = s.screenshotDays
            p[K.temporaryEnabled] = s.temporaryEnabled
            p[K.temporaryDays] = s.temporaryDays
            p[K.duplicatesEnabled] = s.duplicatesEnabled
            p[K.motionEnabled] = s.motionEnabled
            p[K.motionMonths] = s.motionMonths
            p[K.motionAuto] = s.motionAuto
            p[K.photosAuto] = s.photosAuto
            p[K.photosEnabled] = s.photosEnabled
            p[K.photoMonths] = s.photoMonths
            p[K.photoLevel] = s.photoLevel.name
            p[K.schedule] = json.encodeToString(CleanupSchedule.serializer(), s.schedule)
        }
    }

    suspend fun updateScanState(transform: (ScanState) -> ScanState) {
        context.dataStore.edit { p ->
            val s = transform(
                ScanState(
                    forwardAddedSec = p[K.forwardAdded] ?: 0,
                    backlogCursorMs = p[K.backlogCursor],
                    backlogDone = p[K.backlogDone] ?: false,
                    lastBacklogEpochDay = p[K.lastBacklogDay] ?: -1,
                    backlogNotifEpochDay = p[K.notifDay] ?: -1,
                    backlogNotifCount = p[K.notifCount] ?: 0,
                    homeComputedAt = p[K.homeComputedAt] ?: 0,
                    placeNamesVersion = p[K.placeNamesVersion] ?: 0,
                    compressedDatesRepaired = p[K.compressedDatesRepaired] ?: false,
            screenshotsNotifiedAt = p[K.screenshotsNotifiedAt] ?: 0,
            temporaryNotifiedAt = p[K.temporaryNotifiedAt] ?: 0,
            duplicatesNotifiedAt = p[K.duplicatesNotifiedAt] ?: 0,
            motionNotifiedAt = p[K.motionNotifiedAt] ?: 0,
            photosNotifiedAt = p[K.photosNotifiedAt] ?: 0,
            lastAutoCleanupAt = p[K.lastAutoCleanupAt] ?: 0,
                ),
            )
            p[K.forwardAdded] = s.forwardAddedSec
            if (s.backlogCursorMs != null) p[K.backlogCursor] = s.backlogCursorMs else p.remove(K.backlogCursor)
            p[K.backlogDone] = s.backlogDone
            p[K.lastBacklogDay] = s.lastBacklogEpochDay
            p[K.notifDay] = s.backlogNotifEpochDay
            p[K.notifCount] = s.backlogNotifCount
            p[K.homeComputedAt] = s.homeComputedAt
            p[K.placeNamesVersion] = s.placeNamesVersion
            p[K.compressedDatesRepaired] = s.compressedDatesRepaired
            p[K.screenshotsNotifiedAt] = s.screenshotsNotifiedAt
            p[K.temporaryNotifiedAt] = s.temporaryNotifiedAt
            p[K.duplicatesNotifiedAt] = s.duplicatesNotifiedAt
            p[K.motionNotifiedAt] = s.motionNotifiedAt
            p[K.photosNotifiedAt] = s.photosNotifiedAt
            p[K.lastAutoCleanupAt] = s.lastAutoCleanupAt
        }
    }

    private fun settingsFrom(p: Preferences): UserSettings {
        val lat = p[K.homeLat]; val lon = p[K.homeLon]
        return UserSettings(
            onboardingDone = p[K.onboardingDone] ?: false,
            home = if (lat != null && lon != null) LatLon(lat, lon) else null,
            homeLabel = p[K.homeLabel],
            homeSetManually = p[K.homeManual] ?: false,
            minDistanceKm = p[K.minDistanceKm] ?: 1.5,
            minItems = p[K.minItems] ?: 3,
            defaultCreateAlbum = p[K.createAlbum] ?: true,
            albumBaseFolder = p[K.albumBase] ?: "Pictures",
            defaultRemoveBlurry = p[K.removeBlurry] ?: true,
            defaultRemoveDuplicates = p[K.removeDuplicates] ?: true,
            defaultVideoAction = p[K.videoAction]?.let { runCatching { VideoAction.valueOf(it) }.getOrNull() }
                ?: VideoAction.COMPRESS_MEDIUM,
            compressOnlyWhenIdle = p[K.onlyIdle] ?: true,
            backlogMonthsPerDay = p[K.backlogMonths] ?: 1,
            maxBacklogNotificationsPerDay = p[K.backlogNotifMax] ?: 2,
            aiEnabled = p[K.aiEnabled] ?: true,
            leaveOutScreenshots = p[K.leaveOutScreenshots] ?: true,
            ignoredPlaces = p[K.ignoredPlaces]?.let {
                runCatching { json.decodeFromString(ListSerializer(IgnoredPlace.serializer()), it) }.getOrNull()
            } ?: emptyList(),
            ageRuleEnabled = p[K.ageRuleEnabled] ?: false,
            ageRuleMonths = p[K.ageRuleMonths] ?: 15,
            ageRuleAction = p[K.ageRuleAction]?.let { runCatching { VideoAction.valueOf(it) }.getOrNull() } ?: VideoAction.COMPRESS_MEDIUM,
            ageRuleBatchSize = p[K.ageRuleBatch] ?: 10,
            protectFavorites = p[K.protectFavorites] ?: true,
            protectedFolders = p[K.protectedFolders]?.sorted() ?: emptyList(),
            protectedCategoryIds = p[K.protectedCategories]?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet(),
            screenshotsEnabled = p[K.screenshotsEnabled] ?: true,
            screenshotDays = p[K.screenshotDays] ?: 30,
            temporaryEnabled = p[K.temporaryEnabled] ?: true,
            temporaryDays = p[K.temporaryDays] ?: 7,
            duplicatesEnabled = p[K.duplicatesEnabled] ?: true,
            motionEnabled = p[K.motionEnabled] ?: true,
            motionMonths = p[K.motionMonths] ?: 3,
            motionAuto = p[K.motionAuto] ?: true,
            photosAuto = p[K.photosAuto] ?: false,
            photosEnabled = p[K.photosEnabled] ?: false,
            photoMonths = p[K.photoMonths] ?: 24,
            photoLevel = p[K.photoLevel]?.let { runCatching { PhotoLevel.valueOf(it) }.getOrNull() } ?: PhotoLevel.MEDIUM,
            schedule = p[K.schedule]?.let { runCatching { json.decodeFromString(CleanupSchedule.serializer(), it) }.getOrNull() } ?: CleanupSchedule(),
        )
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
