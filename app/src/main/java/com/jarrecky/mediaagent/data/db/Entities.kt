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
)

enum class Suggestion { BLURRY, DUPLICATE }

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
)

enum class TaskStatus { QUEUED, RUNNING, DONE, SKIPPED, FAILED, ORIGINAL_TRASHED }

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
)
