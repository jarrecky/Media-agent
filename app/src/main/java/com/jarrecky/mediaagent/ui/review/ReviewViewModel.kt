package com.jarrecky.mediaagent.ui.review

import android.app.Application
import android.app.PendingIntent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jarrecky.mediaagent.MediaAgentApp
import com.jarrecky.mediaagent.data.db.CompressionTaskEntity
import com.jarrecky.mediaagent.data.db.EventEntity
import com.jarrecky.mediaagent.data.db.EventStatus
import com.jarrecky.mediaagent.data.db.MediaEntity
import com.jarrecky.mediaagent.data.db.Suggestion
import com.jarrecky.mediaagent.data.db.TaskStatus
import com.jarrecky.mediaagent.data.db.VideoChoiceEntity
import com.jarrecky.mediaagent.domain.ai.VideoActionLearner
import com.jarrecky.mediaagent.domain.ai.VideoCategoryMatcher
import com.jarrecky.mediaagent.data.db.loadForMatching
import com.jarrecky.mediaagent.domain.compression.AgeRule
import java.time.ZoneId
import com.jarrecky.mediaagent.domain.ai.Vectors
import com.jarrecky.mediaagent.data.settings.IgnoredPlaces
import com.jarrecky.mediaagent.data.log.ActionKind
import com.jarrecky.mediaagent.data.log.ActionLog
import com.jarrecky.mediaagent.data.log.ActionPayload
import com.jarrecky.mediaagent.data.log.Move
import com.jarrecky.mediaagent.domain.LatLon
import com.jarrecky.mediaagent.domain.compression.VideoAction
import com.jarrecky.mediaagent.ui.formatDateRange
import com.jarrecky.mediaagent.ui.sanitizeFolderName
import com.jarrecky.mediaagent.work.WorkScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReviewState(
    val loading: Boolean = true,
    val event: EventEntity? = null,
    /** Every photo and video of the event, in time order. */
    val media: List<MediaEntity> = emptyList(),
    val suggested: List<MediaEntity> = emptyList(),
    val removeIds: Set<Long> = emptySet(),
    val videos: List<MediaEntity> = emptyList(),
    val videoActions: Map<Long, VideoAction> = emptyMap(),
    val createAlbum: Boolean = true,
    val albumName: String = "",
    val albumBase: String = "Pictures",
    /** Items the user chose to leave out of the album; they stay where they are. */
    val excludeFromAlbum: Set<Long> = emptySet(),
    /** Videos that match one of the user's categories (category name). */
    val categoryMatch: Map<Long, VideoCategoryMatcher.Match> = emptyMap(),
    /** Protected files: shown with a lock, never pre-selected. */
    val protectedIds: Set<Long> = emptySet(),
    /** Videos the old-videos rule applies to. */
    val oldByRule: Set<Long> = emptySet(),
    val ageRuleMonths: Int = 0,
    /** Levels pre-selected from the user's past choices for similar videos. */
    val learned: Map<Long, VideoActionLearner.Suggestion> = emptyMap(),
    /** The album switch was turned off because nothing was left to put in it (not by the user). */
    val albumAutoOff: Boolean = false,
    /** Smart detection is on but its models are still downloading. */
    val aiPending: Boolean = false,
    val applying: Boolean = false,
    val message: String? = null,
    val finished: Boolean = false,
)

/** Media that would be removed (photos marked for trash, videos set to Delete). */
fun ReviewState.removedIds(): Set<Long> =
    removeIds + videoActions.filterValues { it == VideoAction.DELETE }.keys

/** Media that will be moved into the album, given the current choices. */
fun ReviewState.albumItems(): List<MediaEntity> {
    val removed = removedIds()
    return media.filter { it.id !in removed && it.id !in excludeFromAlbum }
}

/**
 * The album switch turns itself off when nothing is left to put in the album (everything removed
 * or left out), and back on when items return, but only if it had turned itself off.
 */
fun ReviewState.withConsistentAlbum(): ReviewState {
    val empty = albumItems().isEmpty()
    return when {
        createAlbum && empty -> copy(createAlbum = false, albumAutoOff = true)
        albumAutoOff && !empty -> copy(createAlbum = true, albumAutoOff = false)
        else -> this
    }
}

class ReviewViewModel(app: Application, private val eventId: Long) : AndroidViewModel(app) {

    private val c = MediaAgentApp.container(app)
    private val _state = MutableStateFlow(ReviewState())
    val state: StateFlow<ReviewState> = _state.asStateFlow()

    /** A system consent dialog the screen must launch next. */
    private val _consent = MutableStateFlow<PendingIntent?>(null)
    val consent: StateFlow<PendingIntent?> = _consent.asStateFlow()

    private sealed interface Step {
        data class Move(val items: List<MediaEntity>, val folder: String) : Step
        data class Trash(val items: List<MediaEntity>) : Step
    }

    private val steps = ArrayDeque<Step>()
    private var anyStepDone = false
    private var allMedia: List<MediaEntity> = emptyList()

    init {
        viewModelScope.launch {
            val event = c.db.events().get(eventId)
            val s = c.settings.current()
            allMedia = c.db.media().forEvent(eventId).filter { !it.generated }
            // Protected files are never pre-selected for removal or compression.
            val protectedIds = c.protection.protectedIds(allMedia)
            val suggested = allMedia.filter { it.suggestion != null }
            val remove = suggested.filter {
                (it.suggestion == Suggestion.BLURRY && s.defaultRemoveBlurry) ||
                    (it.suggestion == Suggestion.DUPLICATE && s.defaultRemoveDuplicates)
            }.map { it.id }.filter { it !in protectedIds }.toSet()
            val videos = allMedia.filter { it.isVideo }
            val examples = c.db.videoChoices().all().mapNotNull { e ->
                runCatching { VideoActionLearner.Example(Vectors.fromBytes(e.embedding), VideoAction.valueOf(e.action)) }.getOrNull()
            }
            val categories = c.db.categories().loadForMatching()
            val now = System.currentTimeMillis()
            val ageRule = if (s.ageRuleEnabled) AgeRule(s.ageRuleMonths, s.ageRuleAction) else null
            val old = videos.filter { v -> ageRule != null && v.takenAt < ageRule.cutoff(now, ZoneId.systemDefault()) }.map { it.id }.toSet()
            val matches = videos.mapNotNull { v ->
                v.videoEmbedding?.let { emb -> VideoCategoryMatcher.match(Vectors.fromBytes(emb), categories)?.let { v.id to it } }
            }.toMap()
            val learned = videos.mapNotNull { v ->
                v.videoEmbedding?.let { emb -> VideoActionLearner.suggest(Vectors.fromBytes(emb), examples)?.let { v.id to it } }
            }.toMap()
            val leaveOut = if (s.leaveOutScreenshots) allMedia.filter { it.contentKind in NOT_FOR_ALBUM }.map { it.id }.toSet() else emptySet()
            val name = event?.let { sanitizeFolderName("${it.placeName ?: "Trip"} ${formatDateRange(it.startAt, it.endAt)}") } ?: ""
            _state.value = ReviewState(
                loading = false,
                event = event,
                media = allMedia,
                suggested = suggested,
                removeIds = remove,
                videos = videos,
                // The user's own categories first, then the old-videos rule, then what was learned
                // from past choices, then the default.
                videoActions = videos.associate {
                    it.id to (
                        VideoAction.KEEP_ORIGINAL.takeIf { _ -> it.id in protectedIds }
                            ?: matches[it.id]?.category?.action
                            ?: ageRule?.action?.takeIf { _ -> it.id in old }
                            ?: learned[it.id]?.action
                            ?: s.defaultVideoAction
                        )
                },
                oldByRule = if (ageRule != null) old else emptySet(),
                ageRuleMonths = s.ageRuleMonths,
                categoryMatch = matches,
                protectedIds = protectedIds,
                learned = learned,
                excludeFromAlbum = leaveOut,
                aiPending = s.aiEnabled && !c.models.allReady(),
                createAlbum = s.defaultCreateAlbum,
                albumName = name,
                albumBase = s.albumBaseFolder,
            )
            edit { it } // e.g. an event of only screenshots has nothing for an album
        }
    }

    fun toggleRemove(id: Long) = edit { st ->
        st.copy(removeIds = if (id in st.removeIds) st.removeIds - id else st.removeIds + id)
    }

    fun setAllSuggested(remove: Boolean) = edit { st ->
        st.copy(removeIds = if (remove) st.suggested.map { it.id }.toSet() else emptySet())
    }

    fun setVideoAction(id: Long, action: VideoAction) = edit { it.copy(videoActions = it.videoActions + (id to action)) }

    /** Level a video had before it was marked for removal, so "Keep" can restore it. */
    private val levelBeforeRemoval = HashMap<Long, VideoAction>()

    /** Marks any photo or video for the trash (or takes the mark back). */
    fun setRemoved(m: MediaEntity, removed: Boolean) = edit { st ->
        if (m.isVideo) {
            val current = st.videoActions[m.id] ?: VideoAction.KEEP_ORIGINAL
            val next = if (removed) {
                if (current != VideoAction.DELETE) levelBeforeRemoval[m.id] = current
                VideoAction.DELETE
            } else {
                levelBeforeRemoval.remove(m.id) ?: VideoAction.KEEP_ORIGINAL
            }
            st.copy(videoActions = st.videoActions + (m.id to next))
        } else {
            st.copy(removeIds = if (removed) st.removeIds + m.id else st.removeIds - m.id)
        }
    }

    fun setAllVideos(action: VideoAction) = edit { st -> st.copy(videoActions = st.videos.associate { it.id to action }) }

    fun toggleInAlbum(id: Long) = edit { st ->
        st.copy(excludeFromAlbum = if (id in st.excludeFromAlbum) st.excludeFromAlbum - id else st.excludeFromAlbum + id)
    }

    fun setCreateAlbum(v: Boolean) = _state.update { it.copy(createAlbum = v, albumAutoOff = false) }

    /**
     * Applies a change to the user's choices and keeps the album switch honest: when nothing is
     * left to put into the album it turns off by itself, and turns back on if items return.
     */
    private fun edit(change: (ReviewState) -> ReviewState) = _state.update { change(it).withConsistentAlbum() }

    fun setAlbumName(v: String) = _state.update { it.copy(albumName = v) }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** "Don't suggest this place": future trips there are treated like home; undo in Settings. */
    fun ignorePlace(radiusKm: Double) = viewModelScope.launch {
        val e = _state.value.event ?: return@launch
        val label = e.placeName ?: String.format(java.util.Locale.US, "%.3f, %.3f", e.centerLat, e.centerLon)
        IgnoredPlaces.add(c, LatLon(e.centerLat, e.centerLon), radiusKm, label)
        _state.update { it.copy(finished = true, message = "$label won't be suggested anymore. You can undo this in Settings.") }
    }

    fun ignoreEvent() = viewModelScope.launch {
        c.db.events().setStatus(eventId, EventStatus.IGNORED)
        _state.update { it.copy(finished = true) }
    }

    fun apply() {
        val st = _state.value
        if (st.applying) return
        val removed = st.removedIds()
        val trash = allMedia.filter { it.id in removed }
        val trashIds = trash.map { it.id }.toSet()
        steps.clear()
        anyStepDone = false
        if (st.createAlbum && st.albumName.isNotBlank()) {
            val folder = "${st.albumBase.trim('/')}/${sanitizeFolderName(st.albumName)}"
            val toMove = allMedia.filter { it.id !in trashIds && it.id !in st.excludeFromAlbum }
            toMove.chunked(CONSENT_CHUNK).forEach { steps += Step.Move(it, folder) }
        }
        trash.chunked(CONSENT_CHUNK).forEach { steps += Step.Trash(it) }
        _state.update { it.copy(applying = true) }
        nextStep()
    }

    private fun nextStep() {
        val step = steps.firstOrNull() ?: return finish()
        val uris = when (step) {
            is Step.Move -> step.items.map { Uri.parse(it.uri) }
            is Step.Trash -> step.items.map { Uri.parse(it.uri) }
        }
        val request = try {
            when (step) {
                is Step.Move -> c.actions.writeRequest(uris)
                is Step.Trash -> c.actions.trashRequest(uris)
            }
        } catch (e: com.jarrecky.mediaagent.platform.MediaActions.NothingLeft) {
            // The files of this step are gone already: nothing to ask, go on with the rest.
            steps.removeFirstOrNull()
            return nextStep()
        } catch (e: Exception) {
            steps.clear()
            _state.update {
                it.copy(
                    applying = false,
                    message = "Android didn't accept the request (${e.message}). " +
                        if (anyStepDone) "Some changes were already made." else "Nothing was changed.",
                )
            }
            return
        }
        _consent.value = request
    }

    /** Called with the result of the system dialog launched for [consent]. */
    fun onConsentResult(granted: Boolean) {
        _consent.value = null
        val step = steps.removeFirstOrNull() ?: return
        if (!granted) {
            steps.clear()
            _state.update {
                it.copy(
                    applying = false,
                    message = if (anyStepDone) "Stopped part-way; some changes were already made." else "Cancelled. Nothing was changed.",
                )
            }
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                when (step) {
                    is Step.Move -> {
                        // Remember where each file was, so the move can be undone from History.
                        val moves = step.items.mapNotNull { m ->
                            val uri = Uri.parse(m.uri)
                            val from = c.actions.relativePathOf(uri)
                            if (from != null && c.actions.moveToFolder(uri, step.folder)) Move(m.uri, from) else null
                        }
                        if (moves.isNotEmpty()) {
                            ActionLog.record(
                                c.db, ActionKind.MOVED_TO_ALBUM, "Moved ${moves.size} files into ${step.folder}",
                                moves.size, ActionPayload(moves = moves),
                            )
                        }
                    }
                    is Step.Trash -> {
                        ActionLog.record(
                            c.db, ActionKind.TRASHED,
                            "Moved ${step.items.size} to the trash from ${_state.value.event?.title ?: "an event"}",
                            step.items.size, ActionPayload(uris = step.items.map { it.uri }),
                        )
                        c.db.media().delete(step.items.map { it.id })
                        allMedia = allMedia.filter { m -> step.items.none { it.id == m.id } }
                    }
                }
            }
            anyStepDone = true
            nextStep()
        }
    }

    private fun finish() {
        viewModelScope.launch {
            val st = _state.value
            val now = System.currentTimeMillis()
            val tasks = allMedia.filter { it.isVideo }.mapNotNull { v ->
                val level = st.videoActions[v.id]?.level ?: return@mapNotNull null
                CompressionTaskEntity(
                    mediaId = v.id, eventId = eventId, sourceUri = v.uri, displayName = v.displayName,
                    level = level.name, status = TaskStatus.QUEUED, originalBytes = v.sizeBytes, updatedAt = now,
                )
            }
            // Learn from what the user actually applied, whether it was suggested or changed.
            c.db.videoChoices().upsert(
                allMedia.filter { it.isVideo && it.videoEmbedding != null }.mapNotNull { v ->
                    st.videoActions[v.id]?.let { VideoChoiceEntity(v.id, v.videoEmbedding!!, it.name, now) }
                },
            )
            if (tasks.isNotEmpty()) {
                c.db.compression().upsert(tasks)
                WorkScheduler.queueCompression(getApplication(), c.settings.current().compressOnlyWhenIdle)
            }
            val album = if (st.createAlbum && st.albumName.isNotBlank()) "${st.albumBase.trim('/')}/${sanitizeFolderName(st.albumName)}" else null
            st.event?.let { c.db.events().update(it.copy(status = EventStatus.DONE, albumPath = album)) }
            _state.update {
                it.copy(
                    applying = false,
                    finished = true,
                    message = if (tasks.isNotEmpty()) "${tasks.size} videos will be compressed while your phone charges." else "Done.",
                )
            }
        }
    }

    companion object {
        /** Content kinds that usually don't belong in a trip album. */
        val NOT_FOR_ALBUM = setOf("SCREENSHOT", "DOCUMENT")

        /** Keeps each consent request well below Binder's transaction size limit. */
        private const val CONSENT_CHUNK = com.jarrecky.mediaagent.platform.MediaActions.MAX_PER_REQUEST
    }
}
