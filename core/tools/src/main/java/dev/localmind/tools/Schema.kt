package dev.localmind.tools

/**
 * Minimal JSON-schema builder for tool arguments.
 *
 * Every byte here is spent from the context budget, so the schemas stay terse.
 * They are also the contract the validator checks against: required fields,
 * types, enums, and unknown keys are all enforced before a tool runs.
 */
object Schema {

    fun obj(vararg properties: Pair<String, String>, required: List<String> = emptyList()): String {
        val props = properties.joinToString(", ") { (name, schema) -> "\"$name\": $schema" }
        val req = required.joinToString(", ") { "\"$it\"" }
        return """{"type":"object","properties":{$props},"required":[$req],"additionalProperties":false}"""
    }

    fun str(description: String, enum: List<String>? = null, maxLength: Int? = null): String {
        val parts = mutableListOf(""""type":"string"""", """"description":"$description"""")
        if (enum != null) parts += """"enum":[${enum.joinToString(",") { "\"$it\"" }}]"""
        if (maxLength != null) parts += """"maxLength":$maxLength"""
        return "{${parts.joinToString(",")}}"
    }

    fun int(description: String, default: Int? = null, minimum: Int? = null, maximum: Int? = null): String {
        val parts = mutableListOf(""""type":"integer"""", """"description":"$description"""")
        if (default != null) parts += """"default":$default"""
        if (minimum != null) parts += """"minimum":$minimum"""
        if (maximum != null) parts += """"maximum":$maximum"""
        return "{${parts.joinToString(",")}}"
    }

    fun bool(description: String): String = """{"type":"boolean","description":"$description"}"""
}
