package com.voxai.local.core.vision

/**
 * One validated tool.
 *
 * Coordinates are normalized integers from 0 to 1000. Absent coordinates stay null.
 */
data class ToolCall(
    val name: String,
    val x: Int? = null,
    val y: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    val target: String? = null,
)

/** Parser result. [Rejected] is never executed. */
sealed class ToolParse {
    data class Ok(val call: ToolCall) : ToolParse()
    data class Rejected(val reason: String) : ToolParse()
}

/**
 * Accepts exactly one `<tool_call>` object with keys `name` and `arguments`.
 *
 * Unknown tools, extra fields, nested tags, and coordinates outside 0..1000 are rejected.
 * The model is not asked to retry inside this function.
 */
object ToolCallParser {
    private val openTag = Regex("<tool_call>", RegexOption.IGNORE_CASE)
    private val closeTag = Regex("</tool_call>", RegexOption.IGNORE_CASE)
    private val toolNames = setOf("tap", "type", "scroll", "navigate", "answer")
    private val directions = setOf("up", "down", "left", "right")
    private val targets = setOf("back", "home", "recents", "notifications")

    /** Parse [modelOutput]. Anything other than one well-formed tool call is [ToolParse.Rejected]. */
    fun parse(modelOutput: String): ToolParse {
        val opens = openTag.findAll(modelOutput).count()
        val closes = closeTag.findAll(modelOutput).count()
        if (opens != 1 || closes != 1) return ToolParse.Rejected("expected exactly one tool_call")
        val start = openTag.find(modelOutput)!!.range.last + 1
        val end = closeTag.find(modelOutput)!!.range.first
        if (end < start) return ToolParse.Rejected("malformed tool_call")
        val body = modelOutput.substring(start, end).trim()
        if (body.contains("<tool_call", ignoreCase = true)) return ToolParse.Rejected("nested tool_call")
        val json = try {
            JsonMini.parse(body)
        } catch (_: JsonParseException) {
            return ToolParse.Rejected("invalid json")
        }
        return validate(json)
    }

    private fun validate(json: JsonValue): ToolParse {
        val obj = json as? JsonValue.Obj ?: return ToolParse.Rejected("tool call must be an object")
        val map = try {
            obj.uniqueMap()
        } catch (_: JsonParseException) {
            return ToolParse.Rejected("duplicate key")
        }
        if (map.keys != setOf("name", "arguments")) return ToolParse.Rejected("unexpected fields")
        val name = (map.getValue("name") as? JsonValue.Str)?.value?.lowercase()
            ?: return ToolParse.Rejected("name must be a string")
        if (name !in toolNames) return ToolParse.Rejected("unknown tool")
        val args = (map.getValue("arguments") as? JsonValue.Obj)?.let {
            try {
                it.uniqueMap()
            } catch (_: JsonParseException) {
                return ToolParse.Rejected("duplicate key")
            }
        } ?: return ToolParse.Rejected("arguments must be an object")
        return when (name) {
            "tap" -> tap(args)
            "type" -> type(args)
            "scroll" -> scroll(args)
            "navigate" -> navigate(args)
            else -> answer(args)
        }
    }

    private fun tap(args: Map<String, JsonValue>): ToolParse {
        if (args.keys != setOf("x", "y")) return ToolParse.Rejected("tap fields")
        val x = integer(args.getValue("x")) ?: return ToolParse.Rejected("tap coordinates")
        val y = integer(args.getValue("y")) ?: return ToolParse.Rejected("tap coordinates")
        return ToolParse.Ok(ToolCall(name = "tap", x = x, y = y))
    }

    private fun type(args: Map<String, JsonValue>): ToolParse {
        if ("text" !in args.keys || !setOf("text", "x", "y").containsAll(args.keys)) {
            return ToolParse.Rejected("type fields")
        }
        if (("x" in args) != ("y" in args)) return ToolParse.Rejected("type coordinates")
        val text = (args.getValue("text") as? JsonValue.Str)?.value ?: return ToolParse.Rejected("type text")
        if (!validText(text, 500)) return ToolParse.Rejected("type text")
        val x = if ("x" in args) integer(args.getValue("x")) ?: return ToolParse.Rejected("type coordinates") else null
        val y = if ("y" in args) integer(args.getValue("y")) ?: return ToolParse.Rejected("type coordinates") else null
        return ToolParse.Ok(ToolCall(name = "type", x = x, y = y, text = text))
    }

    private fun scroll(args: Map<String, JsonValue>): ToolParse {
        if ("direction" !in args.keys || !setOf("direction", "x", "y").containsAll(args.keys)) {
            return ToolParse.Rejected("scroll fields")
        }
        if (("x" in args) != ("y" in args)) return ToolParse.Rejected("scroll coordinates")
        val direction = (args.getValue("direction") as? JsonValue.Str)?.value?.lowercase()
        if (direction !in directions) return ToolParse.Rejected("scroll direction")
        val x = if ("x" in args) integer(args.getValue("x")) ?: return ToolParse.Rejected("scroll coordinates") else null
        val y = if ("y" in args) integer(args.getValue("y")) ?: return ToolParse.Rejected("scroll coordinates") else null
        return ToolParse.Ok(ToolCall(name = "scroll", x = x, y = y, direction = direction))
    }

    private fun navigate(args: Map<String, JsonValue>): ToolParse {
        if (args.keys != setOf("target")) return ToolParse.Rejected("navigate fields")
        val target = (args.getValue("target") as? JsonValue.Str)?.value?.lowercase()
        if (target !in targets) return ToolParse.Rejected("navigate target")
        return ToolParse.Ok(ToolCall(name = "navigate", target = target))
    }

    private fun answer(args: Map<String, JsonValue>): ToolParse {
        if (args.keys != setOf("text")) return ToolParse.Rejected("answer fields")
        val text = (args.getValue("text") as? JsonValue.Str)?.value ?: return ToolParse.Rejected("answer text")
        if (!validText(text, 2000)) return ToolParse.Rejected("answer text")
        return ToolParse.Ok(ToolCall(name = "answer", text = text))
    }

    private fun validText(text: String, max: Int): Boolean {
        if (text.isBlank() || text.length > max) return false
        if (text.contains("<tool_call", ignoreCase = true)) return false
        if (text.any { it.code < 32 && it != '\n' && it != '\t' }) return false
        return true
    }

    private fun integer(value: JsonValue): Int? {
        val number = value as? JsonValue.Num ?: return null
        if (!Regex("^(0|[1-9]\\d*)$").matches(number.raw)) return null
        val parsed = number.raw.toIntOrNull() ?: return null
        if (parsed !in 0..1000) return null
        return parsed
    }
}
