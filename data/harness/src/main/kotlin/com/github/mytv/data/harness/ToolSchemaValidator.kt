package com.github.mytv.data.harness

import com.github.mytv.core.harness.HarnessCatalog
import com.github.mytv.core.harness.JArray
import com.github.mytv.core.harness.JObject
import com.github.mytv.core.harness.Json
import com.github.mytv.core.harness.JsonException

object ToolSchemaValidator {
    const val MAX_ARGUMENT_BYTES = 64 * 1024

    fun validate(toolName: String, rawArguments: String): JObject {
        val definition = HarnessCatalog.tool(toolName) ?: throw JsonException("UNKNOWN_TOOL")
        if (rawArguments.toByteArray(Charsets.UTF_8).size > MAX_ARGUMENT_BYTES) throw JsonException("ARGUMENTS_TOO_LARGE")
        val arguments = try {
            Json.parse(rawArguments.ifBlank { "{}" }) as? JObject ?: throw JsonException("OBJECT_REQUIRED")
        } catch (error: JsonException) {
            throw error
        } catch (error: IllegalArgumentException) {
            throw JsonException("INVALID_JSON")
        }
        val schema = JObject(definition.inputSchema)
        val properties = schema.optJSONObject("properties") ?: JObject()
        val required = schema.optJSONArray("required") ?: JArray()
        for (index in 0 until required.length) {
            val key = required.opt(index)?.toString() ?: continue
            if (!arguments.has(key)) throw JsonException("MISSING_$key")
        }
        arguments.values.keys.forEach { key ->
            if (!properties.has(key)) throw JsonException("UNKNOWN_ARGUMENT_$key")
        }
        properties.values.forEach { (key, rawRule) ->
            if (!arguments.has(key)) return@forEach
            val rule = rawRule as? JObject ?: return@forEach
            val allowed = rule.opt("type")
            val types = when (allowed) {
                is JArray -> (0 until allowed.length).map { allowed.opt(it)?.toString() }
                else -> listOf(allowed?.toString())
            }
            if (!matches(arguments.opt(key), types)) throw JsonException("INVALID_TYPE_$key")
        }
        return arguments
    }

    private fun matches(value: Any?, types: List<String?>): Boolean = types.any { type ->
        when (type) {
            "string" -> value is String
            "boolean" -> value is Boolean
            "number" -> value is Number
            "integer" -> value is Long || value is Int || value is Double && value % 1.0 == 0.0
            "object" -> value is JObject
            "array" -> value is JArray
            "null" -> value == null
            else -> false
        }
    }
}
