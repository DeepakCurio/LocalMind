package dev.localmind.tools

/**
 * Minimal JSON-schema builder. Tool schemas are short enough that a full schema
 * library would be more code than the schemas themselves, and every byte here
 * comes out of the 4096-token context budget.
 */
object Schema {

    fun obj(vararg properties: Pair<String, String>, required: List<String> = emptyList()): String {
        val props = properties.joinToString(", ") { (name, schema) -> "\"$name\": $schema" }
        val req = required.joinToString(", ") { "\"$it\"" }
        return """{"type":"object","properties":{$props},"required":[$req]}"""
    }

    fun str(description: String, enum: List<String>? = null): String =
        if (enum == null) {
            """{"type":"string","description":"$description"}"""
        } else {
            """{"type":"string","description":"$description","enum":[${enum.joinToString(",") { "\"$it\"" }}]}"""
        }

    fun int(description: String, default: Int? = null): String =
        if (default == null) {
            """{"type":"integer","description":"$description"}"""
        } else {
            """{"type":"integer","description":"$description","default":$default}"""
        }

    fun bool(description: String): String = """{"type":"boolean","description":"$description"}"""
}
