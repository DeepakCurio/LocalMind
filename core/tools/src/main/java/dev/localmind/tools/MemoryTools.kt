package dev.localmind.tools

import dev.localmind.data.memory.MemoryRepository
import dev.localmind.inference.ToolSpec
import kotlinx.serialization.json.JsonObject

class MemorySaveTool(private val memory: MemoryRepository) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "memory_save",
        description = "Remember a short fact about the user across conversations, e.g. a GST number or a folder they use.",
        schemaJson = Schema.obj(
            "key" to Schema.str("Short label, e.g. \"gst_number\""),
            "value" to Schema.str("The fact to remember"),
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
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "memory_recall",
        description = "Look up something remembered from an earlier conversation, or search the indexed documents.",
        schemaJson = Schema.obj(
            "query" to Schema.str("What to look for"),
            required = listOf("query"),
        ),
    )

    override suspend fun run(args: JsonObject): ToolResult {
        val query = Args.requiredString(args, "query")
        val exact = memory.get(query)
        if (exact != null) return ToolResult(true, "Remembered: $query", "$query = $exact")

        val documents = memory.searchDocuments(query, topK = 4)
        if (documents.isEmpty()) {
            val recent = memory.recent(8)
            if (recent.isEmpty()) {
                return ToolResult(true, "Nothing stored yet", "Nothing has been remembered and no documents are indexed.")
            }
            return ToolResult(
                true,
                "Nothing matched, showing ${recent.size} recent facts",
                recent.joinToString("\n") { "${it.key} = ${it.value}" },
            )
        }
        val body = documents.joinToString("\n\n") { hit ->
            "From ${hit.source} (part ${hit.ordinal + 1}):\n${hit.text}"
        }
        return ToolResult(true, "${documents.size} passages for \"$query\"", body)
    }
}
