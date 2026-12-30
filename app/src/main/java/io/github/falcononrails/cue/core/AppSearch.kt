package io.github.falcononrails.cue.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** The model may suggest a span of speech. It never picks the target or sends an action. */
object AppSearch {
    private val request = Regex("""\{\s*"search"\s*:\s*"([\p{L}\p{M}\p{N} '&’.-]{1,80})"\s*\}""")

    fun spokenQuery(reply: String, speech: String): String? {
        val phrase = request.matchEntire(reply.trim())?.groupValues?.get(1)?.trim() ?: return null
        if (phrase.none(Char::isLetter)) return null
        // Return the original words, even if the model changed their case.
        val exact = Regex("""(?<![\p{L}\p{M}\p{N}])${Regex.escape(phrase)}(?![\p{L}\p{M}\p{N}])""", RegexOption.IGNORE_CASE)
        return exact.find(speech)?.value
    }

    fun control(screen: UiSnapshot): UiNode? {
        if (screen.packageName.isBlank() || SafetyGuard.isBlockedPackage(screen.packageName)) return null
        val candidates = screen.nodes.filter { node ->
            node.enabled && (node.editable || node.clickable) && node.packageName == screen.packageName &&
                node.isSearchField(allowTypedText = false)
        }
        val fields = candidates.filter { it.editable }
        return if (fields.isEmpty()) candidates.singleOrNull() else fields.singleOrNull()
    }

    // The window can still be animating while the model loads. Only bounds may change.
    fun sameControl(before: UiSnapshot, after: UiSnapshot): Boolean {
        if (before.packageName != after.packageName || before.windowId != after.windowId) return false
        val old = control(before) ?: return false
        val fresh = control(after) ?: return false
        return old.copy(
            boundsLeft = fresh.boundsLeft, boundsRight = fresh.boundsRight,
            boundsTop = fresh.boundsTop, boundsBottom = fresh.boundsBottom,
        ) == fresh
    }

    /** A search button can open a sheet before the actual editor. Recheck each screen. */
    suspend fun run(
        query: String,
        speech: String,
        initial: UiSnapshot,
        capture: () -> UiSnapshot,
        perform: suspend (AgentAction, UiSnapshot) -> Boolean,
    ): Boolean {
        var screen = initial
        var target = control(screen) ?: return false
        val opened = mutableSetOf<Pair<String, String>>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val action = if (target.editable) {
                AgentAction.TypeText(query, target.id, submit = true)
            } else {
                if (opened.size >= 2 || !opened.add(target.viewId to target.displayLabel())) return false
                AgentAction.TapNode(target.id, target.displayLabel())
            }
            if (SafetyGuard.evaluate(action, screen, speech).verdict != SafetyVerdict.ALLOW) return false
            if (!perform(action, screen)) return false
            if (target.editable) return true

            var next: UiNode? = null
            for (attempt in 1..12) {
                delay(65L)
                screen = capture()
                if (screen.packageName != initial.packageName) return false
                val candidate = control(screen) ?: continue
                if (candidate.editable || (attempt >= 4 && (candidate.viewId to candidate.displayLabel()) !in opened)) {
                    next = candidate
                    break
                }
            }
            target = next ?: return false
        }
    }
}
