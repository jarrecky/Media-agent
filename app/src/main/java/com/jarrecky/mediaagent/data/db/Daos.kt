package com.jarrecky.mediaagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {
    /** Re-scans must not wipe event assignments or analysis results. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(items: List<MediaEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MediaEntity)

    @Query("SELECT * FROM media WHERE eventId IS NULL AND generated = 0 ORDER BY takenAt")
    suspend fun unassigned(): List<MediaEntity>

    @Query("SELECT * FROM media WHERE eventId = :eventId ORDER BY takenAt")
    suspend fun forEvent(eventId: Long): List<MediaEntity>

    @Query("SELECT * FROM media WHERE eventId = :eventId ORDER BY takenAt")
    fun observeForEvent(eventId: Long): Flow<List<MediaEntity>>

    /** Uris of an event's photos in time order: just enough for a thumbnail strip. */
    @Query("SELECT uri FROM media WHERE eventId = :eventId AND isVideo = 0 AND generated = 0 ORDER BY takenAt")
    suspend fun photoUrisForEvent(eventId: Long): List<String>

    /** Compressed copies this app created. */
    @Query("SELECT * FROM media WHERE generated = 1 AND isVideo = 1")
    suspend fun generatedVideos(): List<MediaEntity>

    /**
     * Screenshots taken before [cutoff] that the user hasn't chosen to keep, outside events that
     * are still waiting for review (those are handled there).
     */
    @Query(
        "SELECT * FROM media WHERE isVideo = 0 AND generated = 0 AND takenAt < :cutoff " +
            "AND (displayName LIKE 'Screenshot%' OR contentKind = 'SCREENSHOT') " +
            "AND id NOT IN (SELECT mediaId FROM review_decisions WHERE rule = 'SCREENSHOTS') " +
            "AND (eventId IS NULL OR eventId NOT IN (SELECT id FROM events WHERE status IN ('NEEDS_REVIEW', 'ANALYZING'))) " +
            "ORDER BY takenAt",
    )
    suspend fun screenshotCandidates(cutoff: Long): List<MediaEntity>

    /** Recent photos not yet checked for "taken only for a moment" (screenshots have their own rule). */
    @Query(
        "SELECT * FROM media WHERE isVideo = 0 AND generated = 0 AND temporary IS NULL AND takenAt >= :since " +
            "AND displayName NOT LIKE 'Screenshot%' ORDER BY takenAt DESC",
    )
    suspend fun temporaryUnchecked(since: Long): List<MediaEntity>

    @Query("UPDATE media SET temporary = :temporary WHERE id = :id")
    suspend fun setTemporary(id: Long, temporary: Boolean)

    /**
     * Temporary photos (detected, or marked by the user via Share) whose time is up: taken, or
     * marked, before [cutoff]. Kept ones, screenshots and photos in events waiting for review
     * are left out.
     */
    @Query(
        "SELECT m.* FROM media m LEFT JOIN review_decisions d ON d.mediaId = m.id AND d.rule = 'TEMPORARY' AND d.decision = 'MARKED' " +
            "WHERE m.isVideo = 0 AND m.generated = 0 AND (m.temporary = 1 OR d.mediaId IS NOT NULL) " +
            "AND MAX(m.takenAt, COALESCE(d.decidedAt, 0)) < :cutoff " +
            "AND m.id NOT IN (SELECT mediaId FROM review_decisions WHERE rule = 'TEMPORARY' AND decision = 'KEEP') " +
            "AND m.displayName NOT LIKE 'Screenshot%' " +
            "AND (m.eventId IS NULL OR m.eventId NOT IN (SELECT id FROM events WHERE status IN ('NEEDS_REVIEW', 'ANALYZING'))) " +
            "ORDER BY m.takenAt",
    )
    suspend fun temporaryCandidates(cutoff: Long): List<MediaEntity>

    /** Every analysed photo, light-weight, for the library-wide duplicate search. */
    @Query(
        "SELECT id, dHash AS hash, width, height, sizeBytes, sharpness, takenAt FROM media " +
            "WHERE isVideo = 0 AND generated = 0 AND dHash IS NOT NULL AND sharpness IS NOT NULL",
    )
    suspend fun hashedPhotos(): List<com.jarrecky.mediaagent.domain.cleanup.HashedPhoto>

    /** Photos not analysed yet (no sharpness/hash), newest first. */
    @Query("SELECT * FROM media WHERE isVideo = 0 AND generated = 0 AND sharpness IS NULL ORDER BY takenAt DESC LIMIT :limit")
    suspend fun unanalysedPhotos(limit: Int): List<MediaEntity>

    @Query("SELECT * FROM media WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MediaEntity>

    /** Media in events the user still has to review (those decisions are made there). */
    @Query("SELECT id FROM media WHERE eventId IN (SELECT id FROM events WHERE status IN ('NEEDS_REVIEW', 'ANALYZING'))")
    suspend fun idsInPendingEvents(): List<Long>

    @Query("SELECT * FROM media WHERE isVideo = 0 AND generated = 0 AND hasMotion IS NULL AND mimeType = 'image/jpeg' ORDER BY takenAt LIMIT :limit")
    suspend fun motionUnchecked(limit: Int): List<MediaEntity>

    @Query("UPDATE media SET hasMotion = :hasMotion, motionBytes = :motionBytes WHERE id = :id")
    suspend fun setMotion(id: Long, hasMotion: Boolean?, motionBytes: Long?)

    /**
     * Big JPEGs taken before [cutoff], largest first: not motion photos (their own rule goes
     * first), not recompressed before, not kept by the user, not in events waiting for review.
     */
    @Query(
        "SELECT * FROM media WHERE isVideo = 0 AND generated = 0 AND mimeType = 'image/jpeg' AND slimmed = 0 " +
            "AND hasMotion = 0 AND takenAt < :cutoff AND sizeBytes > :minBytes " +
            "AND id NOT IN (SELECT mediaId FROM review_decisions WHERE rule = 'OLD_PHOTOS') " +
            "AND (eventId IS NULL OR eventId NOT IN (SELECT id FROM events WHERE status IN ('NEEDS_REVIEW', 'ANALYZING'))) " +
            "ORDER BY sizeBytes DESC LIMIT :limit",
    )
    suspend fun oldPhotoCandidates(cutoff: Long, minBytes: Long, limit: Int): List<MediaEntity>

    @Query("UPDATE media SET slimmed = :slimmed WHERE id = :id")
    suspend fun setSlimmed(id: Long, slimmed: Boolean)

    @Query("UPDATE media SET sizeBytes = :sizeBytes WHERE id = :id")
    suspend fun setSize(id: Long, sizeBytes: Long)

    /** Motion photos taken before [cutoff] that the user hasn't chosen to keep moving. */
    @Query(
        "SELECT * FROM media WHERE hasMotion = 1 AND takenAt < :cutoff " +
            "AND id NOT IN (SELECT mediaId FROM review_decisions WHERE rule = 'MOTION_PHOTOS') " +
            "AND (eventId IS NULL OR eventId NOT IN (SELECT id FROM events WHERE status IN ('NEEDS_REVIEW', 'ANALYZING'))) " +
            "ORDER BY motionBytes DESC",
    )
    suspend fun motionCandidates(cutoff: Long): List<MediaEntity>

    @Query("UPDATE media SET hasCode = :hasCode WHERE id = :id")
    suspend fun setHasCode(id: Long, hasCode: Boolean)

    @Query("SELECT * FROM media WHERE id = :id")
    suspend fun get(id: Long): MediaEntity?

    /**
     * Old videos the age rule may still decide about: not created by this app, not part of an event
     * the user reviewed or still has to review (videos at ignored places do count), and not queued yet.
     */
    @Query(
        "SELECT * FROM media WHERE isVideo = 1 AND generated = 0 AND ruleChecked = 0 AND takenAt < :cutoff " +
            "AND (eventId IS NULL OR eventId IN (SELECT id FROM events WHERE status = 'IGNORED')) " +
            "AND id NOT IN (SELECT mediaId FROM compression_tasks) ORDER BY takenAt",
    )
    suspend fun ageRuleCandidates(cutoff: Long): List<MediaEntity>

    @Query("UPDATE media SET ruleChecked = 1 WHERE id = :id")
    suspend fun markRuleChecked(id: Long)

    @Query("UPDATE media SET ruleChecked = 0 WHERE ruleChecked = 1")
    suspend fun resetRuleChecked()

    @Query("UPDATE media SET videoEmbedding = :embedding WHERE id = :id")
    suspend fun setVideoEmbedding(id: Long, embedding: ByteArray)

    @Query("SELECT COUNT(*) FROM media WHERE eventId IS NOT NULL AND id IN (:ids)")
    suspend fun countAssigned(ids: List<Long>): Int

    @Query("UPDATE media SET eventId = :eventId WHERE id IN (:ids)")
    suspend fun assign(ids: List<Long>, eventId: Long)

    @Query("UPDATE media SET sharpness = :sharpness, dHash = :hash WHERE id = :id")
    suspend fun setAnalysis(id: Long, sharpness: Double?, hash: Long?)

    @Query(
        "UPDATE media SET embedding = :embedding, contentKind = :contentKind, aiBlurry = :aiBlurry, " +
            "eyesClosed = :eyesClosed, videoEmbedding = :videoEmbedding, aiAnalyzed = :complete WHERE id = :id",
    )
    suspend fun setAi(
        id: Long,
        embedding: ByteArray?,
        contentKind: String?,
        aiBlurry: Float?,
        eyesClosed: Boolean?,
        videoEmbedding: ByteArray?,
        complete: Boolean,
    )

    @Query("UPDATE media SET suggestion = :suggestion WHERE id = :id")
    suspend fun setSuggestion(id: Long, suggestion: Suggestion?)

    @Query("DELETE FROM media WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM media")
    fun observeCount(): Flow<Int>
}

@Dao
interface EventDao {
    @Insert
    suspend fun insert(event: EventEntity): Long

    @Update
    suspend fun update(event: EventEntity)

    @Query("SELECT * FROM events WHERE id = :id")
    suspend fun get(id: Long): EventEntity?

    @Query("SELECT * FROM events WHERE id = :id")
    fun observe(id: Long): Flow<EventEntity?>

    @Query("SELECT * FROM events ORDER BY startAt DESC")
    fun observeAll(): Flow<List<EventEntity>>

    @Query("SELECT * FROM events WHERE status = :status ORDER BY startAt DESC")
    suspend fun withStatus(status: EventStatus): List<EventEntity>

    @Query("UPDATE events SET status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: EventStatus)

    /** Events left without any media (e.g. duplicates from overlapping scans in older versions). */
    @Query("SELECT id FROM events WHERE status != 'DONE' AND id NOT IN (SELECT eventId FROM media WHERE eventId IS NOT NULL)")
    suspend fun emptyEventIds(): List<Long>

    @Query("DELETE FROM events WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("UPDATE events SET notifiedAt = :at WHERE id = :id")
    suspend fun setNotified(id: Long, at: Long)
}

@Dao
interface CompressionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tasks: List<CompressionTaskEntity>)

    @Update
    suspend fun update(task: CompressionTaskEntity)

    @Query("SELECT * FROM compression_tasks WHERE status = 'QUEUED' ORDER BY originalBytes DESC")
    suspend fun pending(): List<CompressionTaskEntity>

    @Query("UPDATE compression_tasks SET status = 'QUEUED' WHERE status = 'RUNNING'")
    suspend fun resetRunning()

    /** "Try again" for a skipped or failed video. */
    @Query("UPDATE compression_tasks SET status = 'QUEUED', attempts = 0, error = NULL, outputBytes = NULL, outputUri = NULL, notified = 0 WHERE mediaId = :mediaId")
    suspend fun requeue(mediaId: Long)

    @Query("SELECT * FROM compression_tasks WHERE status = 'DONE' ORDER BY updatedAt")
    suspend fun doneAwaitingCleanup(): List<CompressionTaskEntity>

    @Query("SELECT * FROM compression_tasks ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<CompressionTaskEntity>>

    @Query("SELECT * FROM compression_tasks WHERE source = 'AGE_RULE' ORDER BY updatedAt DESC")
    fun observeOldVideos(): Flow<List<CompressionTaskEntity>>

    @Query("SELECT COUNT(*) FROM compression_tasks WHERE source = 'AGE_RULE' AND batchDay = :day")
    suspend fun countInBatch(day: Long): Int

    /** Old-video tasks finished compressing that no notification has mentioned yet. */
    @Query("SELECT * FROM compression_tasks WHERE source = 'AGE_RULE' AND status = 'DONE' AND notified = 0")
    suspend fun unnotifiedOldVideos(): List<CompressionTaskEntity>

    /** All old videos compressed and waiting for the user's check (not only new ones). */
    @Query("SELECT * FROM compression_tasks WHERE source = 'AGE_RULE' AND status = 'DONE'")
    suspend fun oldVideosAwaitingReview(): List<CompressionTaskEntity>

    @Query("UPDATE compression_tasks SET notified = 1 WHERE mediaId IN (:ids)")
    suspend fun markNotified(ids: List<Long>)

    @Query("UPDATE compression_tasks SET status = :status, updatedAt = :now WHERE mediaId IN (:ids)")
    suspend fun setStatus(ids: List<Long>, status: TaskStatus, now: Long)

    /** Compress again at another level, as part of today's batch. */
    @Query(
        "UPDATE compression_tasks SET status = 'QUEUED', level = :level, attempts = 0, error = NULL, outputBytes = NULL, " +
            "outputUri = NULL, notified = 0, batchDay = :day, updatedAt = :now WHERE mediaId = :mediaId",
    )
    suspend fun requeueAtLevel(mediaId: Long, level: String, day: Long, now: Long)

    @Query("UPDATE compression_tasks SET status = 'ORIGINAL_TRASHED' WHERE mediaId IN (:ids)")
    suspend fun markOriginalsTrashed(ids: List<Long>)
}

@Dao
interface VideoChoiceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(choices: List<VideoChoiceEntity>)

    @Query("SELECT * FROM video_choices")
    suspend fun all(): List<VideoChoiceEntity>

    @Query("SELECT COUNT(*) FROM video_choices")
    fun observeCount(): Flow<Int>

    @Query("DELETE FROM video_choices")
    suspend fun deleteAll()
}

@Dao
interface CategoryDao {
    @Insert
    suspend fun insert(category: VideoCategoryEntity): Long

    @Update
    suspend fun update(category: VideoCategoryEntity)

    @Query("SELECT * FROM video_categories ORDER BY createdAt")
    fun observeAll(): Flow<List<VideoCategoryEntity>>

    @Query("SELECT * FROM video_categories")
    suspend fun all(): List<VideoCategoryEntity>

    @Insert
    suspend fun insertExamples(examples: List<CategoryExampleEntity>)

    @Query("SELECT * FROM category_examples ORDER BY addedAt")
    fun observeExamples(): Flow<List<CategoryExampleEntity>>

    @Query("SELECT * FROM category_examples")
    suspend fun allExamples(): List<CategoryExampleEntity>

    @Query("SELECT * FROM category_examples WHERE categoryId = :categoryId")
    suspend fun examplesOf(categoryId: Long): List<CategoryExampleEntity>

    @Query("DELETE FROM category_examples WHERE id = :exampleId")
    suspend fun deleteExample(exampleId: Long)

    @Query("DELETE FROM category_examples WHERE categoryId = :categoryId")
    suspend fun deleteExamplesOf(categoryId: Long)

    @Query("DELETE FROM video_categories WHERE id = :categoryId")
    suspend fun delete(categoryId: Long)
}

@Dao
interface ActionLogDao {
    @Insert
    suspend fun insert(entry: ActionLogEntity): Long

    @Query("SELECT * FROM action_log ORDER BY at DESC LIMIT 500")
    fun observeRecent(): Flow<List<ActionLogEntity>>

    @Query("UPDATE action_log SET undoneAt = :at WHERE id = :id")
    suspend fun markUndone(id: Long, at: Long)

    @Query("UPDATE action_log SET title = :title, itemCount = :itemCount, payload = :payload WHERE id = :id")
    suspend fun updateContent(id: Long, title: String, itemCount: Int, payload: String)

    /** Payloads of in-place edits, to tell which backups are still referenced. */
    @Query("SELECT payload FROM action_log WHERE kind = 'REPLACED_IN_PLACE'")
    suspend fun replacedPayloads(): List<String>
}

@Dao
interface ReviewDecisionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(decisions: List<ReviewDecisionEntity>)

    @Query("SELECT mediaId FROM review_decisions WHERE rule = :rule AND decision = 'KEEP'")
    suspend fun keptIds(rule: String): List<Long>

    @Query("DELETE FROM review_decisions WHERE rule = :rule")
    suspend fun forgetRule(rule: String)
}
