package com.jarrecky.mediaagent.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.room.withTransaction

@Database(
    entities = [
        MediaEntity::class, EventEntity::class, CompressionTaskEntity::class, VideoChoiceEntity::class,
        VideoCategoryEntity::class, CategoryExampleEntity::class, ActionLogEntity::class,
        ReviewDecisionEntity::class,
    ],
    version = 11,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3, spec = AppDatabase.DropVideoKind::class),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
    ],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun media(): MediaDao
    abstract fun events(): EventDao
    abstract fun compression(): CompressionDao
    abstract fun videoChoices(): VideoChoiceDao
    abstract fun categories(): CategoryDao
    abstract fun actionLog(): ActionLogDao
    abstract fun reviewDecisions(): ReviewDecisionDao

    /** v3 replaced the built-in video labels with learning from the user's own choices. */
    @DeleteColumn(tableName = "media", columnName = "videoKind")
    class DropVideoKind : AutoMigrationSpec

    /**
     * Inserts the event and assigns its media in one transaction. Returns null, creating
     * nothing, if any of the media already belongs to an event, so the same photos can
     * never end up in two events.
     */
    suspend fun createEvent(event: EventEntity, mediaIds: List<Long>): Long? = withTransaction {
        val taken = mediaIds.chunked(500).sumOf { media().countAssigned(it) }
        if (taken > 0) return@withTransaction null
        val id = events().insert(event)
        mediaIds.chunked(500).forEach { media().assign(it, id) }
        id
    }

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "media-agent.db").build()
    }
}
