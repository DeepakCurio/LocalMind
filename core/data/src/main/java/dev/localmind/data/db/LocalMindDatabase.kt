package dev.localmind.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        AuditEntity::class,
        MemoryEntity::class,
        ChunkEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class LocalMindDatabase : RoomDatabase() {

    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun audit(): AuditDao
    abstract fun memory(): MemoryDao
    abstract fun chunks(): ChunkDao

    companion object {
        fun build(context: Context): LocalMindDatabase =
            Room.databaseBuilder(context, LocalMindDatabase::class.java, "localmind.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
