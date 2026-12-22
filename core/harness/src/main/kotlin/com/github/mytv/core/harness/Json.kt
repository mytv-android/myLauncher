package com.github.mytv.core.harness

class JsonException(message: String) : IllegalArgumentException(message)

class JArray constructor(values: List<Any?>) {
    val values: MutableList<Any?> = values.toMutableList()
    constructor() : this(emptyList())
    constructor(text: String) : this(parseArray(text))

    val length: Int get() = values.size
    fun put(value: Any?): JArray = apply { values += value }
    fun get(index: Int): Any? = values[index]
    fun opt(index: Int): Any? = values.getOrNull(index)
    fun getJSONObject(index: Int): JObject = optJSONObject(index) ?: throw JsonException("Expected object at $index")
    fun optJSONObject(index: Int): JObject? = opt(index) as? JObject
    override fun toString(): String = Json.stringify(this)
}

class JObject internal constructor(val values: LinkedHashMap<String, Any?>) {
    constructor() : this(linkedMapOf())
    constructor(text: String) : this(parseObject(text))
    constructor(map: Map<String, Any?>) : this(linkedMapOf()) {
        map.forEach { (key, value) -> values[key] = Json.wrap(value) }
    }

    val length: Int get() = values.size
    fun has(key: String): Boolean = values.containsKey(key)
    fun opt(key: String): Any? = values[key]
    fun put(key: String, value: Any?): JObject = apply { values[key] = Json.wrap(value) }
    fun optString(key: String, fallback: String = ""): String {
        val value = values[key] ?: return fallback
        return when (value) {
            is String -> value
            is Number, is Boolean -> value.toString()
            else -> value.toString()
        }
    }
    fun optLong(key: String, fallback: Long = 0): Long = when (val value = values[key]) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: fallback
        else -> fallback
    }
    fun optInt(key: String, fallback: Int = 0): Int = when (val value = values[key]) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: fallback
        else -> fallback
    }
    fun getInt(key: String): Int = optInt(key, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
        ?: throw JsonException("Expected integer at $key")
    fun optBoolean(key: String, fallback: Boolean = false): Boolean = when (val value = values[key]) {
        is Boolean -> value
        is String -> value.toBooleanStrictOrNull() ?: fallback
        else -> fallback
    }
    fun optJSONObject(key: String): JObject? = values[key] as? JObject
    fun getJSONObject(key: String): JObject = optJSONObject(key) ?: throw JsonException("Expected object at $key")
    fun optJSONArray(key: String): JArray? = values[key] as? JArray
    override fun toString(): String = Json.stringify(this)
}

object Json {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.space()
        require(parser.end()) { "Unexpected trailing content" }
        return value
    }

    internal fun wrap(value: Any?): Any? = when (value) {
        null, is String, is Number, is Boolean, is JObject, is JArray -> value
        is Map<*, *> -> JObject(value.entries.associate { (key, item) -> key.toString() to wrap(item) })
        is Collection<*> -> JArray(value.map { wrap(it) }.toMutableList())
        is Array<*> -> JArray(value.map { wrap(it) }.toMutableList())
        else -> value.toString()
    }

    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is JObject -> value.values.entries.joinToString(",", "{", "}") { (key, item) -> "${quote(key)}:${stringify(item)}" }
        is JArray -> value.values.joinToString(",", "[", "]", transform = ::stringify)
        is Map<*, *> -> stringify(wrap(value))
        is Collection<*> -> stringify(wrap(value))
        is String -> quote(value)
        is Boolean -> value.toString()
        is Double, is Float -> {
            val number = (value as Number).toDouble()
            require(number.isFinite()) { "Non-finite JSON number" }
            value.toString()
        }
        is Number -> value.toString()
        else -> quote(value.toString())
    }

    fun quote(value: String): String = buildString(value.length + 2) {
        append('"')
        value.forEach { char ->
            when (char) {
                '"', '\\' -> append('\\').append(char)
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char < ' ') append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }

    private class Parser(private val text: String) {
        private var index = 0
        fun end() = index >= text.length
        fun space() { while (index < text.length && text[index].isWhitespace()) index++ }

        fun value(): Any? {
            space()
            require(index < text.length) { "Unexpected end of JSON" }
            return when (val char = text[index]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> stringValue()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (char == '-' || char.isDigit()) numberValue() else throw JsonException("Unexpected character $char")
            }
        }

        private fun objectValue(): JObject {
            index++
            val out = JObject()
            space()
            if (index < text.length && text[index] == '}') { index++; return out }
            while (true) {
                space()
                require(index < text.length && text[index] == '"') { "Expected object key" }
                val key = stringValue()
                space()
                require(index < text.length && text[index] == ':') { "Expected ':'" }
                index++
                out.put(key, value())
                space()
                require(index < text.length) { "Unterminated object" }
                when (text[index]) {
                    ',' -> index++
                    '}' -> { index++; return out }
                    else -> throw JsonException("Expected ',' or '}'")
                }
            }
        }

        private fun arrayValue(): JArray {
            index++
            val out = JArray()
            space()
            if (index < text.length && text[index] == ']') { index++; return out }
            while (true) {
                out.put(value())
                space()
                require(index < text.length) { "Unterminated array" }
                when (text[index]) {
                    ',' -> index++
                    ']' -> { index++; return out }
                    else -> throw JsonException("Expected ',' or ']'")
                }
            }
        }

        private fun stringValue(): String {
            require(text[index++] == '"') { "Expected string" }
            val out = StringBuilder()
            while (index < text.length) {
                when (val char = text[index++]) {
                    '"' -> return out.toString()
                    '\\' -> {
                        require(index < text.length) { "Unterminated escape" }
                        when (val escaped = text[index++]) {
                            '"', '\\', '/' -> out.append(escaped)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                require(index + 4 <= text.length) { "Invalid unicode escape" }
                                out.append(text.substring(index, index + 4).toInt(16).toChar())
                                index += 4
                            }
                            else -> throw JsonException("Invalid escape $escaped")
                        }
                    }
                    else -> out.append(char)
                }
            }
            throw JsonException("Unterminated string")
        }

        private fun numberValue(): Any {
            val start = index
            if (text[index] == '-') index++
            while (index < text.length && text[index].isDigit()) index++
            var decimal = false
            if (index < text.length && text[index] == '.') {
                decimal = true; index++
                while (index < text.length && text[index].isDigit()) index++
            }
            if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                decimal = true; index++
                if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                while (index < text.length && text[index].isDigit()) index++
            }
            val raw = text.substring(start, index)
            require(raw != "-" && raw.any { it.isDigit() }) { "Invalid number" }
            return if (decimal) raw.toDouble() else raw.toLongOrNull() ?: raw.toDouble()
        }

        private fun literal(raw: String, value: Any?): Any? {
            require(text.startsWith(raw, index)) { "Invalid literal" }
            index += raw.length
            return value
        }
    }
}

private fun parseObject(text: String): LinkedHashMap<String, Any?> =
    (Json.parse(text) as? JObject)?.values ?: throw JsonException("Expected JSON object")

private fun parseArray(text: String): MutableList<Any?> =
    (Json.parse(text) as? JArray)?.values ?: throw JsonException("Expected JSON array")
