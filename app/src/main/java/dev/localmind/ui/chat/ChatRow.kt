package dev.localmind.ui.chat

import dev.localmind.inference.Stats
import dev.localmind.tools.ErrorCode

sealed interface ChatRow {
    val id: Long

    data class User(override val id: Long, val text: String) : ChatRow

    data class Assistant(
        override val id: Long,
        val text: String = "",
        val reasoning: String = "",
        val tools: List<ToolRow> = emptyList(),
        val streaming: Boolean = false,
        val stats: Stats? = null,
    ) : ChatRow

    data class Notice(override val id: Long, val text: String) : ChatRow
}

data class ToolRow(
    val name: String,
    val args: String,
    val status: ToolStatus,
    val summary: String = "",
    val durationMs: Long = 0,
    val code: ErrorCode = ErrorCode.NONE,
)

enum class ToolStatus { RUNNING, OK, FAILED, WAITING }
