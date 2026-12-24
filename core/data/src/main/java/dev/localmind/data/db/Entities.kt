package dev.localmind.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "messages",
    indices = [Index("conversationId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: String,
    val role: String,
    val content: String,
    /** Reasoning block, kept separately so the UI can collapse it. */
    val reasoning: String? = null,
    val toolName: String? = null,
    val toolArgs: String? = null,
    val toolResult: String? = null,
    val toolOk: Boolean? = null,
    val toolMs: Long? = null,
    val tokensPerSecond: Double? = null,
    val createdAt: Long,
)

@Entity(tableName = "audit")
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val tool: String,
    val args: String,
    /** SHA-256 of the tool result, so a record can be matched without storing
     *  the whole file the tool touched. */
    val resultHash: String,
    val decision: String,
    val ok: Boolean,
    val summary: String,
)

@Entity(tableName = "memory")
data class MemoryEntity(
    @PrimaryKey val key: String,
    val value: String,
    val updatedAt: Long,
)

@Entity(tableName = "doc_chunks", indices = [Index("source")])
data class ChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val source: String,
    val ordinal: Int,
    val text: String,
)
