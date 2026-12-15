package com.jarrecky.mediaagent.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One photo or video known to MediaStore. [id] is the MediaStore `_ID` (unique across images and videos). */
@Entity(
    tableName = "media",
    indices = [Index("eventId"), Index("takenAt")],
)
data class MediaEntity(
    @PrimaryKey val id: Long,
    val uri: String,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val takenAt: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val latitude: Double?,
    val longitude: Double?,
    val eventId: Long? = null,
    val sharpness: Double? = null,
    val dHash: Long? = null,
    val suggestion: Suggestion? = null,
    /** Created by this app (compressed copy); never part of event detection. */
    val generated: Boolean = false,
    /** All AI models were available and have looked at this item. */
    @ColumnInfo(defaultValue = "0") val aiAnalyzed: Boolean = false,
    /** MediaPipe image embedding (quantized, 1 byte per dimension), for similarity. */
    val embedding: ByteArray? = null,
    /** SigLIP content label when confident: SCREENSHOT, DOCUMENT, PEOPLE, PLACE, FOOD, OTHER. */
    val contentKind: String? = null,
    /** SigLIP probability (0..1) that the photo is blurry. */
    val aiBlurry: Float? = null,
    /** Face Landmarker: someone clearly visible has both eyes closed. Null when no faces were found. */
    val eyesClosed: Boolean? = null,
    /** SigLIP "fingerprint" of a video (mean of a few frames, 768 float32), to learn from past choices. */
    val videoEmbedding: ByteArray? = null,
    /** The old-videos rule has already decided about this video (reset when the rule or categories change). */
    @ColumnInfo(defaultValue = "0") val ruleChecked: Boolean = false,
    /** Contains a QR code or barcode (ticket, boarding pass...). Null until checked. */
    val hasCode: Boolean? = null,
    /** SigLIP thinks it was taken only to remember something for a moment. Null until checked. */
    val temporary: Boolean? = null,
    /** JPEG with a video appended (motion photo). Null until checked. */
    val hasMotion: Boolean? = null,
    /** Size of the appended video, i.e. what removing it saves. */
    val motionBytes: Long? = null,
    /** Already recompressed by the old-photos rule; never suggested again. */
    @ColumnInfo(defaultValue = "0") val slimmed: Boolean = false,
)

/** A compression level the user applied to a video: the examples the app learns from. */
@Entity(tableName = "video_choices")
data class VideoChoiceEntity(
    @PrimaryKey val mediaId: Long,
    val embedding: ByteArray,
    val action: String,
    val decidedAt: Long,
)

fun MediaEntity.latLonOrNull(): com.jarrecky.mediaagent.domain.LatLon? =
    if (latitude != null && longitude != null) com.jarrecky.mediaagent.domain.LatLon(latitude, longitude) else null

enum class Suggestion { BLURRY, DUPLICATE, EYES_CLOSED }

enum class EventStatus {
    /** Found, photos are being analysed. */
    ANALYZING,
    /** Waiting for the user to decide. Shown in the app, notified (subject to the daily cap). */
    NEEDS_REVIEW,
    /** User applied a decision. */
    DONE,
    /** User said "leave this event alone". */
    IGNORED,
}

@Entity(tableName = "events")
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val placeName: String?,
    val startAt: Long,
    val endAt: Long,
    val centerLat: Double,
    val centerLon: Double,
    val photoCount: Int,
    val videoCount: Int,
    val totalBytes: Long,
    val videoBytes: Long,
    val status: EventStatus,
    /** Found while scanning old media (as opposed to a trip that just ended). */
    val fromBacklog: Boolean,
    val notifiedAt: Long? = null,
    val createdAt: Long,
    val albumPath: String? = null,
    /** Ignored because the user chose "don't suggest this place"; restored if they undo it. */
    @ColumnInfo(defaultValue = "0") val ignoredForPlace: Boolean = false,
)

enum class TaskStatus {
    QUEUED, RUNNING, DONE, SKIPPED, FAILED, ORIGINAL_TRASHED,
    /** User undid an automatic compression: copy deleted, original kept, never touched again. */
    REVERTED,
    /** User deleted the video: original trashed and copy deleted. */
    DELETED,
}

/** A video waiting to be compressed while the phone is idle and charging. */
@Entity(tableName = "compression_tasks", indices = [Index("eventId"), Index("status")])
data class CompressionTaskEntity(
    @PrimaryKey val mediaId: Long,
    val eventId: Long,
    val sourceUri: String,
    val displayName: String,
    val level: String,
    val status: TaskStatus,
    val originalBytes: Long,
    val outputBytes: Long? = null,
    val outputUri: String? = null,
    val attempts: Int = 0,
    val error: String? = null,
    @ColumnInfo(defaultValue = "0") val updatedAt: Long = 0,
    /** Who queued it: [SOURCE_EVENT] (the user, in an event review) or [SOURCE_AGE_RULE]. */
    @ColumnInfo(defaultValue = "EVENT") val source: String = SOURCE_EVENT,
    /** Day (epoch day) of the old-videos batch this belongs to. */
    val batchDay: Long? = null,
    /** The "I reduced the size of N old videos" notification already covered it. */
    @ColumnInfo(defaultValue = "0") val notified: Boolean = false,
) {
    companion object {
        /** [eventId] of videos queued by the old-videos rule that belong to no event. */
        const val NO_EVENT = 0L
        const val SOURCE_EVENT = "EVENT"
        const val SOURCE_AGE_RULE = "AGE_RULE"
    }
}

/** A user-defined video category, e.g. "Dance classes" -> High compression. */
@Entity(tableName = "video_categories")
data class VideoCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val action: String,
    val createdAt: Long,
)

/** One example video the user picked for a category: its SigLIP fingerprint and a small thumbnail. */
@Entity(tableName = "category_examples", indices = [Index("categoryId")])
data class CategoryExampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val categoryId: Long,
    val embedding: ByteArray,
    /** JPEG in the app's files folder; the picked video itself is only readable for a short time. */
    val thumbnailPath: String?,
    val addedAt: Long,
)

/** One thing the app did to the user's files, with what is needed to undo it. */
@Entity(tableName = "action_log", indices = [Index("at")])
data class ActionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    /** See [com.jarrecky.mediaagent.data.log.ActionKind]. */
    val kind: String,
    val title: String,
    val itemCount: Int,
    /** JSON, see [com.jarrecky.mediaagent.data.log.ActionPayload]. */
    val payload: String,
    val undoneAt: Long? = null,
)

/** "Keep this" answers to cleanup suggestions, so the same file isn't suggested again by that rule. */
@Entity(tableName = "review_decisions", primaryKeys = ["mediaId", "rule"])
data class ReviewDecisionEntity(
    val mediaId: Long,
    /** [com.jarrecky.mediaagent.domain.cleanup.CleanupRule] name. */
    val rule: String,
    val decision: String,
    val decidedAt: Long,
)
