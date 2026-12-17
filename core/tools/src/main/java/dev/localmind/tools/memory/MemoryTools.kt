package dev.localmind.tools.memory

import dev.localmind.data.memory.MemoryRepository
import dev.localmind.inference.ToolSpec
import dev.localmind.tools.Args
import dev.localmind.tools.Schema
import dev.localmind.tools.Tier
import dev.localmind.tools.Tool
import dev.localmind.tools.ToolResult
import kotlinx.serialization.json.JsonObject

class MemorySaveTool(private val memory: MemoryRepository) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "memory_save",
        description = "Remember a short project fact across sessions, e.g. the build command.",
        schemaJson = Schema.obj(
            "key" to Schema.str("Short label, e.g. \"build_command\""),
            "value" to Schema.str("The fact"),
            required = listOf("key", "value"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val key = Args.requiredString(args, "key")
        val value = Args.requiredString(args, "value")
        memory.save(key, value)
        return ToolResult(true, "Remembered \"$key\"", "Saved: $key = $value")
    }
}

class MemoryRecallTool(private val memory: MemoryRepository) : Tool {
    override val tier = Tier.AUTO_READ
    override val spec = ToolSpec(
        name = "memory_recall",
        description = "Look up a remembered fact, or search indexed document passages.",
        schemaJson = Schema.obj(
            "query" to Schema.str("What to look for"),
            required = listOf("query"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val query = Args.requiredString(args, "query")
        memory.get(query)?.let { return ToolResult(true, "Remembered: $query", "$query = $it") }

        val documents = memory.searchDocuments(query, topK = 4)
        if (documents.isEmpty()) {
            val recent = memory.recent(8)
            if (recent.isEmpty()) {
                return ToolResult(true, "Nothing stored", "No facts remembered and no documents indexed.")
            }
            return ToolResult(
                true,
                "No match, showing ${recent.size} recent facts",
                recent.joinToString("\n") { "${it.key} = ${it.value}" },
            )
        }
        return ToolResult(
            true,
            "${documents.size} passages for \"$query\"",
            documents.joinToString("\n\n") { "From ${it.source} (part ${it.ordinal + 1}):\n${it.text}" },
        )
    }
}
