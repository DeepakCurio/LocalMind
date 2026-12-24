package dev.localmind.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Argument accessors. Missing required arguments throw, and the orchestrator
 *  turns that into a correction for the model rather than a silent default. */
object Args {

    fun string(args: JsonObject, key: String, default: String? = null): String? =
        (args[key] as? JsonPrimitive)?.contentOrNull ?: default

    fun requiredString(args: JsonObject, key: String): String =
        string(args, key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing required argument \"$key\"")

    fun int(args: JsonObject, key: String, default: Int): Int =
        runCatching { args[key]?.jsonPrimitive?.intOrNull }.getOrNull() ?: default

    fun bool(args: JsonObject, key: String, default: Boolean): Boolean =
        runCatching { args[key]?.jsonPrimitive?.contentOrNull?.toBooleanStrict() }.getOrNull() ?: default
}
