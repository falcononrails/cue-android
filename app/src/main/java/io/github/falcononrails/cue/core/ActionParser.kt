package io.github.falcononrails.cue.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

/**
 * Parses Gemma 4's structured JSON action outputs into typed [AgentAction]s.
 * Handles markdown code fences, `<thought>...</thought>` blocks, and plain-text answers cleanly.
 */
object ActionParser {

    private val thoughtRegex = Regex("""<thought>.*?</thought>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val codeFenceRegex = Regex("""```(?:json)?\s*(.*?)\s*```""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** A reply based on screen content can never dispatch an action for a question. */
    fun forGoal(
        rawOutput: String,
        visualQa: Boolean,
        highlightOnly: Boolean,
        contentIds: Set<Int> = emptySet(),
    ): AgentAction {
        val parsed = parse(rawOutput)
        if (parsed is AgentAction.Answer || parsed is AgentAction.Done || parsed is AgentAction.Blocked) return parsed
        if (visualQa) return AgentAction.Answer(rawOutput.replace(thoughtRegex, "").trim())
        if (!highlightOnly) return parsed
        if (parsed is AgentAction.TapNode && parsed.nodeId in contentIds) return parsed
        return when (parsed) {
            is AgentAction.HighlightNode, is AgentAction.HighlightCoordinate -> parsed
            is AgentAction.TapNode -> AgentAction.HighlightNode(parsed.nodeId, parsed.label)
            is AgentAction.TapCoordinate -> AgentAction.HighlightCoordinate(parsed.normX, parsed.normY, parsed.reason)
            else -> AgentAction.Answer("I couldn't locate that on screen.")
        }
    }

    fun parse(rawOutput: String): AgentAction {
        val stripped = rawOutput
            .replace(thoughtRegex, "")
            .trim()

        if (stripped.isEmpty()) {
            return AgentAction.Answer("I couldn't read a response from the screen.")
        }

        val jsonCandidate = codeFenceRegex.matchEntire(stripped)?.groupValues?.get(1)?.trim() ?: stripped
        if (jsonCandidate.startsWith("{") && jsonCandidate.endsWith("}")) {
            try {
                val obj = JsonParser.parseString(jsonCandidate).asJsonObject
                parseJsonObject(obj)?.let { return it }
            } catch (_: Exception) {
                // Fall through to plain-text answer
            }
        }

        return AgentAction.Answer(stripped)
    }

    private fun parseJsonObject(obj: JsonObject): AgentAction? {
        if (obj.size() == 1) {
            obj.idOrNull("tap")?.let { return AgentAction.TapNode(it) }
            obj.idOrNull("circle")?.let { return AgentAction.HighlightNode(it) }
        }
        val action = obj.stringOrNull("action")?.lowercase(Locale.ROOT) ?: return null
        return when (action) {
            "tap_id", "click_id", "tap_node" -> {
                val id = obj.idOrNull("id") ?: return null
                val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                AgentAction.TapNode(nodeId = id, label = reason)
            }

            "tap_xy", "click_xy", "tap", "click" -> {
                val id = obj.idOrNull("id")
                if (obj.has("id") && id == null) return null
                if (id != null) {
                    val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                    return AgentAction.TapNode(nodeId = id, label = reason)
                }
                val x = obj.intOrNull("x")?.takeIf { it in 0..1000 } ?: return null
                val y = obj.intOrNull("y")?.takeIf { it in 0..1000 } ?: return null
                val reason = obj.stringOrNull("reason").orEmpty()
                AgentAction.TapCoordinate(normX = x, normY = y, reason = reason)
            }

            "type", "type_text", "input" -> {
                val text = obj.stringOrNull("text") ?: return null
                val id = obj.idOrNull("id")
                if (obj.has("id") && id == null) return null
                val submit = obj.booleanOrFalse("submit")
                AgentAction.TypeText(text = text, nodeId = id, submit = submit)
            }

            "scroll", "swipe" -> {
                val dir = when (obj.stringOrNull("direction")?.lowercase(Locale.ROOT)) {
                    "up" -> ScrollDirection.UP
                    "left" -> ScrollDirection.LEFT
                    "right" -> ScrollDirection.RIGHT
                    "down" -> ScrollDirection.DOWN
                    else -> return null
                }
                AgentAction.Scroll(dir)
            }

            "navigate", "nav", "system" -> {
                val target = when (obj.stringOrNull("target")?.lowercase(Locale.ROOT)) {
                    "home" -> NavigateTarget.HOME
                    "recents", "overview" -> NavigateTarget.RECENTS
                    "notifications" -> NavigateTarget.NOTIFICATIONS
                    "quick_settings" -> NavigateTarget.QUICK_SETTINGS
                    "back" -> NavigateTarget.BACK
                    else -> return null
                }
                AgentAction.Navigate(target)
            }

            "launch_app", "open_app" -> {
                val app = obj.stringOrNull("app") ?: return null
                AgentAction.LaunchApp(appName = app)
            }

            "circle_id", "highlight_id" -> {
                val id = obj.idOrNull("id") ?: return null
                val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                AgentAction.HighlightNode(nodeId = id, label = reason)
            }

            "circle_xy", "highlight_xy", "circle", "highlight" -> {
                val id = obj.idOrNull("id")
                if (obj.has("id") && id == null) return null
                if (id != null) {
                    val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                    return AgentAction.HighlightNode(nodeId = id, label = reason)
                }
                val x = obj.intOrNull("x")?.takeIf { it in 0..1000 } ?: return null
                val y = obj.intOrNull("y")?.takeIf { it in 0..1000 } ?: return null
                val reason = obj.stringOrNull("reason").orEmpty()
                AgentAction.HighlightCoordinate(normX = x, normY = y, reason = reason)
            }

            "answer", "reply", "say" -> {
                val text = obj.stringOrNull("text") ?: obj.stringOrNull("answer") ?: return null
                AgentAction.Answer(text.trim())
            }

            "wait" -> {
                val ms = obj.intOrNull("ms")?.toLong()?.coerceIn(100L, 5000L) ?: 600L
                AgentAction.Wait(ms)
            }

            "done", "finish", "complete" -> {
                val summary = obj.stringOrNull("summary") ?: obj.stringOrNull("text") ?: "Done."
                AgentAction.Done(summary.trim())
            }

            "blocked", "refuse" -> {
                val reason = obj.stringOrNull("reason") ?: "Action blocked by safety guardrails."
                AgentAction.Blocked(reason.trim())
            }

            else -> null
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.idOrNull(key: String): Int? = intOrNull(key)?.takeIf { it > 0 }

    private fun JsonObject.intOrNull(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()

    private fun JsonObject.booleanOrFalse(key: String): Boolean =
        if (has(key) && !get(key).isJsonNull) {
            try {
                get(key).asBoolean
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
}
