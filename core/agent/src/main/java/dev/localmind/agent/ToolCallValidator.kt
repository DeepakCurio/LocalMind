package dev.localmind.agent

import dev.localmind.tools.Tool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Strict argument validation against the tool's own JSON schema.
 *
 * The blueprint's rule: reject unknown fields, missing required fields, wrong
 * types, out-of-range numbers and oversized arguments — and never coerce a bad
 * argument into a dangerous default. A refusal here becomes a correction for the
 * model, not an exception for the user.
 */
class ToolCallValidator(private val json: Json = Json { ignoreUnknownKeys = true }) {

    sealed interface Verdict {
        data object Valid : Verdict
        data class Invalid(val reason: String) : Verdict
    }

    fun validate(tool: Tool, argsJson: String): Verdict {
        if (argsJson.toByteArray(Charsets.UTF_8).size > tool.maxArgumentBytes) {
            return Verdict.Invalid("Arguments are larger than ${tool.maxArgumentBytes} bytes")
        }
        val args = runCatching { json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull()
            ?: return Verdict.Invalid("arguments must be a JSON object")
        return validateObject(tool, args)
    }

    fun validateObject(tool: Tool, args: JsonObject): Verdict {
        val schema = runCatching {
            json.parseToJsonElement(tool.spec.schemaJson) as? JsonObject
        }.getOrNull() ?: return Verdict.Valid // no schema: nothing to check against

        val properties = (schema["properties"] as? JsonObject)?.keys ?: emptySet()
        val required = (schema["required"] as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: emptyList()

        for (key in args.keys) {
            if (key !in properties) {
                return Verdict.Invalid("Unknown argument \"$key\". Allowed: ${properties.joinToString(", ")}")
            }
        }
        for (key in required) {
            if (args[key] == null) return Verdict.Invalid("Missing required argument \"$key\"")
        }

        val propertySchemas = schema["properties"] as? JsonObject ?: return Verdict.Valid
        for ((key, value) in args) {
            val spec = propertySchemas[key] as? JsonObject ?: continue
            val problem = checkValue(key, value, spec)
            if (problem != null) return Verdict.Invalid(problem)
        }
        return Verdict.Valid
    }

    private fun checkValue(
        key: String,
        value: kotlinx.serialization.json.JsonElement,
        spec: JsonObject,
    ): String? {
        val primitive = value as? JsonPrimitive ?: return "\"$key\" must be a single value"
        return when (spec["type"]?.jsonPrimitive?.contentOrNull) {
            "string" -> {
                // A JSON number or boolean is not a string, even though its
                // content is printable: accepting it would silently coerce a
                // bad argument into a valid one.
                if (!primitive.isString) return "\"$key\" must be a string"
                val text = primitive.contentOrNull ?: return "\"$key\" must be a string"
                val maxLength = spec["maxLength"]?.jsonPrimitive?.intOrNull
                if (maxLength != null && text.length > maxLength) {
                    return "\"$key\" is longer than $maxLength characters"
                }
                val enum = (spec["enum"] as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                if (!enum.isNullOrEmpty() && text !in enum) {
                    return "\"$key\" must be one of ${enum.joinToString(", ")}"
                }
                null
            }

            "integer" -> {
                if (primitive.isString) return "\"$key\" must be an integer"
                val number = primitive.intOrNull ?: return "\"$key\" must be an integer"
                val minimum = spec["minimum"]?.jsonPrimitive?.intOrNull
                val maximum = spec["maximum"]?.jsonPrimitive?.intOrNull
                if (minimum != null && number < minimum) return "\"$key\" must be at least $minimum"
                if (maximum != null && number > maximum) return "\"$key\" must be at most $maximum"
                null
            }

            "boolean" -> when {
                primitive.isString -> "\"$key\" must be true or false"
                primitive.booleanOrNull == null -> "\"$key\" must be true or false"
                else -> null
            }
            else -> null
        }
    }
}
