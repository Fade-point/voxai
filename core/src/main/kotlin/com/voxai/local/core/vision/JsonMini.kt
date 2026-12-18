package com.voxai.local.core.vision

/** Thrown by [JsonMini] for malformed JSON. Callers turn this into a rejected tool call. */
class JsonParseException(message: String) : IllegalArgumentException(message)

/** JSON value tree. Numbers keep their source text so integer checks can reject `1.0` and exponents. */
sealed class JsonValue {
    data class Obj(val fields: List<Pair<String, JsonValue>>) : JsonValue()
    data class Arr(val items: List<JsonValue>) : JsonValue()
    data class Str(val value: String) : JsonValue()
    data class Num(val raw: String) : JsonValue()
    data class Bool(val value: Boolean) : JsonValue()
    data object Null : JsonValue()
}

/** Object fields as a map. Duplicate keys throw [JsonParseException] instead of last-wins. */
fun JsonValue.Obj.uniqueMap(): Map<String, JsonValue> {
    val map = LinkedHashMap<String, JsonValue>()
    for ((key, value) in fields) {
        if (map.containsKey(key)) throw JsonParseException("duplicate key")
        map[key] = value
    }
    return map
}

/**
 * Small JSON parser for model tool calls.
 *
 * One value, no trailing data, no duplicate keys, no raw control characters in strings.
 */
object JsonMini {
    /** Parse [input] or throw [JsonParseException]. */
    fun parse(input: String): JsonValue = Parser(input).parseDocument()

    private class Parser(private val source: String) {
        private var index = 0

        fun parseDocument(): JsonValue {
            val value = parseValue()
            skipWs()
            if (index != source.length) throw JsonParseException("trailing data")
            return value
        }

        private fun parseValue(): JsonValue {
            skipWs()
            if (index >= source.length) throw JsonParseException("unexpected end")
            return when (source[index]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonValue.Str(parseString())
                't' -> {
                    literal("true")
                    JsonValue.Bool(true)
                }
                'f' -> {
                    literal("false")
                    JsonValue.Bool(false)
                }
                'n' -> {
                    literal("null")
                    JsonValue.Null
                }
                else -> parseNumber()
            }
        }

        private fun parseObject(): JsonValue.Obj {
            expect('{')
            skipWs()
            val fields = mutableListOf<Pair<String, JsonValue>>()
            if (peek('}')) {
                expect('}')
                return JsonValue.Obj(fields)
            }
            while (true) {
                skipWs()
                if (index >= source.length || source[index] != '"') throw JsonParseException("object key must be a string")
                val key = parseString()
                skipWs()
                expect(':')
                fields += key to parseValue()
                skipWs()
                when {
                    peek('}') -> {
                        expect('}')
                        break
                    }
                    peek(',') -> expect(',')
                    else -> throw JsonParseException("expected comma or end of object")
                }
            }
            return JsonValue.Obj(fields)
        }

        private fun parseArray(): JsonValue.Arr {
            expect('[')
            skipWs()
            val items = mutableListOf<JsonValue>()
            if (peek(']')) {
                expect(']')
                return JsonValue.Arr(items)
            }
            while (true) {
                items += parseValue()
                skipWs()
                when {
                    peek(']') -> {
                        expect(']')
                        break
                    }
                    peek(',') -> expect(',')
                    else -> throw JsonParseException("expected comma or end of array")
                }
            }
            return JsonValue.Arr(items)
        }

        private fun parseString(): String {
            expect('"')
            val out = StringBuilder()
            while (index < source.length) {
                val char = source[index++]
                when (char) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (index >= source.length) throw JsonParseException("bad escape")
                        when (val escaped = source[index++]) {
                            '"', '\\', '/' -> out.append(escaped)
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > source.length) throw JsonParseException("bad unicode")
                                val hex = source.substring(index, index + 4)
                                if (!hex.all { it.isHex() }) throw JsonParseException("bad unicode")
                                out.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> throw JsonParseException("bad escape")
                        }
                    }
                    else -> {
                        if (char.code < 0x20) throw JsonParseException("raw control in string")
                        out.append(char)
                    }
                }
            }
            throw JsonParseException("unterminated string")
        }

        private fun parseNumber(): JsonValue.Num {
            val start = index
            if (peek('-')) index++
            if (index >= source.length || !source[index].isDigit()) throw JsonParseException("bad number")
            if (source[index] == '0') {
                index++
            } else {
                while (index < source.length && source[index].isDigit()) index++
            }
            if (index < source.length && source[index] == '.') {
                index++
                if (index >= source.length || !source[index].isDigit()) throw JsonParseException("bad number")
                while (index < source.length && source[index].isDigit()) index++
            }
            if (index < source.length && (source[index] == 'e' || source[index] == 'E')) {
                index++
                if (index < source.length && (source[index] == '+' || source[index] == '-')) index++
                if (index >= source.length || !source[index].isDigit()) throw JsonParseException("bad number")
                while (index < source.length && source[index].isDigit()) index++
            }
            return JsonValue.Num(source.substring(start, index))
        }

        private fun literal(word: String) {
            if (!source.startsWith(word, index)) throw JsonParseException("expected $word")
            index += word.length
        }

        private fun expect(char: Char) {
            if (index >= source.length || source[index] != char) throw JsonParseException("expected $char")
            index++
        }

        private fun peek(char: Char): Boolean = index < source.length && source[index] == char

        private fun skipWs() {
            while (index < source.length && source[index].isWhitespace()) index++
        }

        private fun Char.isHex(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
    }
}
