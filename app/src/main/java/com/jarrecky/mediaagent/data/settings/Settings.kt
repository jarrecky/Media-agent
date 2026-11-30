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
import androidx.datastore.preferences.preferencesDataStore
import com.jarrecky.mediaagent.domain.LatLon
import com.jarrecky.mediaagent.domain.compression.VideoAction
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
    /** Suggested action for videos that look like a class or workshop recap. */
    val lessonVideoAction: VideoAction = VideoAction.COMPRESS_HIGH,
    /** Suggested action for videos that look like a performance or showcase. */
    val performanceVideoAction: VideoAction = VideoAction.COMPRESS_LIGHT,
    /** Pre-select screenshots and photos of documents to stay out of albums. */
    val leaveOutScreenshots: Boolean = true,
    /** Places the user asked never to suggest as events/albums. */
    val ignoredPlaces: List<IgnoredPlace> = emptyList(),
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
        val lessonAction = stringPreferencesKey("lesson_video_action")
        val performanceAction = stringPreferencesKey("performance_video_action")
        val leaveOutScreenshots = booleanPreferencesKey("leave_out_screenshots")
        val ignoredPlaces = stringPreferencesKey("ignored_places")

        val forwardAdded = longPreferencesKey("scan_forward_added")
        val backlogCursor = longPreferencesKey("scan_backlog_cursor")
        val backlogDone = booleanPreferencesKey("scan_backlog_done")
        val lastBacklogDay = longPreferencesKey("scan_last_backlog_day")
        val notifDay = longPreferencesKey("scan_notif_day")
        val notifCount = intPreferencesKey("scan_notif_count")
        val homeComputedAt = longPreferencesKey("scan_home_computed_at")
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
            p[K.lessonAction] = s.lessonVideoAction.name
            p[K.performanceAction] = s.performanceVideoAction.name
            p[K.leaveOutScreenshots] = s.leaveOutScreenshots
            p[K.ignoredPlaces] = json.encodeToString(ListSerializer(IgnoredPlace.serializer()), s.ignoredPlaces)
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
                ),
            )
            p[K.forwardAdded] = s.forwardAddedSec
            if (s.backlogCursorMs != null) p[K.backlogCursor] = s.backlogCursorMs else p.remove(K.backlogCursor)
            p[K.backlogDone] = s.backlogDone
            p[K.lastBacklogDay] = s.lastBacklogEpochDay
            p[K.notifDay] = s.backlogNotifEpochDay
            p[K.notifCount] = s.backlogNotifCount
            p[K.homeComputedAt] = s.homeComputedAt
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
            lessonVideoAction = p[K.lessonAction].toVideoAction() ?: VideoAction.COMPRESS_HIGH,
            performanceVideoAction = p[K.performanceAction].toVideoAction() ?: VideoAction.COMPRESS_LIGHT,
            leaveOutScreenshots = p[K.leaveOutScreenshots] ?: true,
            ignoredPlaces = p[K.ignoredPlaces]?.let {
                runCatching { json.decodeFromString(ListSerializer(IgnoredPlace.serializer()), it) }.getOrNull()
            } ?: emptyList(),
        )
    }

    private fun String?.toVideoAction() = this?.let { runCatching { VideoAction.valueOf(it) }.getOrNull() }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
