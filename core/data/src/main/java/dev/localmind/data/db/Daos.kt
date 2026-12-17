package dev.localmind.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun byId(id: String): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE conversations SET updatedAt = :at, title = COALESCE(:title, title) WHERE id = :id")
    suspend fun touch(id: String, at: Long, title: String?)
}

@Dao
interface MessageDao {

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    fun observe(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, id ASC")
    suspend fun list(conversationId: String): List<MessageEntity>

    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Query("UPDATE messages SET content = :content, reasoning = :reasoning WHERE id = :id")
    suspend fun updateContent(id: Long, content: String, reasoning: String?)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun clear(conversationId: String)
}

@Dao
interface AuditDao {

    @Insert
    suspend fun insert(record: AuditEntity)

    @Query("SELECT * FROM audit ORDER BY at DESC LIMIT :limit")
    fun observeRecent(limit: Int = 300): Flow<List<AuditEntity>>

    @Query("SELECT * FROM audit ORDER BY at DESC")
    suspend fun all(): List<AuditEntity>

    @Query("DELETE FROM audit")
    suspend fun clear()
}

@Dao
interface MemoryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(memory: MemoryEntity)

    @Query("SELECT * FROM memory WHERE `key` = :key")
    suspend fun get(key: String): MemoryEntity?

    @Query("SELECT * FROM memory ORDER BY updatedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int = 20): List<MemoryEntity>

    @Query("SELECT * FROM memory ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("DELETE FROM memory WHERE `key` = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM memory")
    suspend fun clear()
}

@Dao
interface ChunkDao {

    @Insert
    suspend fun insertAll(chunks: List<ChunkEntity>)

    @Query("SELECT * FROM doc_chunks")
    suspend fun all(): List<ChunkEntity>

    @Query("SELECT * FROM doc_chunks WHERE source = :source")
    suspend fun forSource(source: String): List<ChunkEntity>

    @Query("DELETE FROM doc_chunks WHERE source = :source")
    suspend fun clearSource(source: String)

    @Query("DELETE FROM doc_chunks")
    suspend fun clear()
}
