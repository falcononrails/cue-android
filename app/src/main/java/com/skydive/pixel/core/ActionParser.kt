package com.skydive.pixel.core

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

    fun parse(rawOutput: String): AgentAction {
        val stripped = rawOutput
            .replace(thoughtRegex, "")
            .trim()

        if (stripped.isEmpty()) {
            return AgentAction.Answer("I couldn't read a response from the screen.")
        }

        val jsonCandidate = extractJsonObject(stripped)
        if (jsonCandidate != null) {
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
        val action = obj.stringOrNull("action")?.lowercase(Locale.ROOT) ?: return null
        return when (action) {
            "tap_id", "click_id", "tap_node" -> {
                val id = obj.intOrNull("id") ?: return null
                val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                AgentAction.TapNode(nodeId = id, label = reason)
            }

            "tap_xy", "click_xy", "tap", "click" -> {
                val id = obj.intOrNull("id")
                if (id != null) {
                    val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                    return AgentAction.TapNode(nodeId = id, label = reason)
                }
                val x = obj.intOrNull("x")?.coerceIn(0, 1000) ?: return null
                val y = obj.intOrNull("y")?.coerceIn(0, 1000) ?: return null
                val reason = obj.stringOrNull("reason").orEmpty()
                AgentAction.TapCoordinate(normX = x, normY = y, reason = reason)
            }

            "type", "type_text", "input" -> {
                val text = obj.stringOrNull("text") ?: return null
                val id = obj.intOrNull("id")
                val submit = obj.booleanOrFalse("submit")
                AgentAction.TypeText(text = text, nodeId = id, submit = submit)
            }

            "scroll", "swipe" -> {
                val dir = when (obj.stringOrNull("direction")?.lowercase(Locale.ROOT)) {
                    "up" -> ScrollDirection.UP
                    "left" -> ScrollDirection.LEFT
                    "right" -> ScrollDirection.RIGHT
                    else -> ScrollDirection.DOWN
                }
                AgentAction.Scroll(dir)
            }

            "navigate", "nav", "system" -> {
                val target = when (obj.stringOrNull("target")?.lowercase(Locale.ROOT)) {
                    "home" -> NavigateTarget.HOME
                    "recents", "overview" -> NavigateTarget.RECENTS
                    "notifications" -> NavigateTarget.NOTIFICATIONS
                    "quick_settings" -> NavigateTarget.QUICK_SETTINGS
                    else -> NavigateTarget.BACK
                }
                AgentAction.Navigate(target)
            }

            "launch_app", "open_app" -> {
                val app = obj.stringOrNull("app") ?: return null
                AgentAction.LaunchApp(appName = app)
            }

            "circle_id", "highlight_id" -> {
                val id = obj.intOrNull("id") ?: return null
                val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                AgentAction.HighlightNode(nodeId = id, label = reason)
            }

            "circle_xy", "highlight_xy", "circle", "highlight" -> {
                val id = obj.intOrNull("id")
                if (id != null) {
                    val reason = obj.stringOrNull("reason") ?: obj.stringOrNull("label").orEmpty()
                    return AgentAction.HighlightNode(nodeId = id, label = reason)
                }
                val x = obj.intOrNull("x")?.coerceIn(0, 1000) ?: return null
                val y = obj.intOrNull("y")?.coerceIn(0, 1000) ?: return null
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

    private fun extractJsonObject(text: String): String? {
        val fenced = codeFenceRegex.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (fenced != null && fenced.startsWith("{") && fenced.endsWith("}")) {
            return fenced
        }
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        if (has(key) && !get(key).isJsonNull) get(key).asString else null

    private fun JsonObject.intOrNull(key: String): Int? =
        if (has(key) && !get(key).isJsonNull) {
            try {
                get(key).asDouble.toInt()
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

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
