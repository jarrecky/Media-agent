package com.jarrecky.mediaagent.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction

@Database(
    entities = [MediaEntity::class, EventEntity::class, CompressionTaskEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun media(): MediaDao
    abstract fun events(): EventDao
    abstract fun compression(): CompressionDao

    /** Inserts the event and assigns its media in one transaction. */
    suspend fun createEvent(event: EventEntity, mediaIds: List<Long>): Long = withTransaction {
        val id = events().insert(event)
        mediaIds.chunked(500).forEach { media().assign(it, id) }
        id
    }

    companion object {
        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "media-agent.db").build()
    }
}
