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

    private val alternateInput = Regex("""\b(image|camera|photo|lens|voice|sound|vocale|vocal|microphone|scanner)\b""")

    fun control(screen: UiSnapshot): UiNode? {
        if (screen.packageName.isBlank() || SafetyGuard.isBlockedPackage(screen.packageName)) return null
        val candidates = screen.nodes.filter { node ->
            node.enabled && (node.editable || node.clickable) && node.packageName == screen.packageName &&
                node.isSearchField(allowTypedText = false) && !alternateInput.containsMatchIn(
                    FastPathRouter.normalize(node.contentDescription + " " + node.viewId.substringAfterLast('/')),
                )
        }
        val fields = candidates.filter { it.editable }
        if (fields.isNotEmpty()) return fields.singleOrNull()
        // A placeholder, its magnifier and its container may all belong to one button.
        // On a search tab, prefer the input hint over the selected tab or page title.
        val controls = candidates.filterNot { it.selected }.distinctBy { it.actionKey() }
        return controls.singleOrNull() ?: controls.singleOrNull { it.text.isNotBlank() } ?: controls.singleOrNull {
            it.hintText.isNotEmpty() || it.displayLabel().trim().contains(' ')
        }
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
        fun key(node: UiNode) = Triple(node.viewId, node.displayLabel(), node.actionKey())
        val opened = mutableSetOf<Triple<String, String, List<Int>>>()
        while (true) {
            currentCoroutineContext().ensureActive()
            val action = if (target.editable) {
                AgentAction.TypeText(query, target.id, submit = true)
            } else {
                if (opened.size >= 2 || !opened.add(key(target))) return false
                AgentAction.TapNode(target.id, target.displayLabel())
            }
            if (SafetyGuard.evaluate(action, screen, speech).verdict != SafetyVerdict.ALLOW) return false
            if (!perform(action, screen)) {
                // Layouts often change during launch. Never retry a submission
                // after the editor has accepted any text.
                delay(110)
                val fresh = capture()
                if (fresh.packageName != screen.packageName || fresh.windowId != screen.windowId) return false
                val replacement = control(fresh) ?: return false
                if (replacement.editable != target.editable || replacement.viewId != target.viewId ||
                    replacement.displayLabel() != target.displayLabel() ||
                    target.editable && replacement.text.isNotBlank()) return false
                val retry = if (replacement.editable) AgentAction.TypeText(query, replacement.id, true)
                    else AgentAction.TapNode(replacement.id, replacement.displayLabel())
                if (SafetyGuard.evaluate(retry, fresh, speech).verdict != SafetyVerdict.ALLOW ||
                    !perform(retry, fresh)) return false
            }
            if (target.editable) return true

            var next: UiNode? = null
            for (attempt in 1..24) {
                delay(65L)
                screen = capture()
                if (screen.packageName.isBlank()) continue
                if (screen.packageName != initial.packageName) return false
                val candidate = control(screen) ?: continue
                if (candidate.editable && attempt >= 2 || (attempt >= 4 && key(candidate) !in opened)) {
                    next = candidate
                    break
                }
            }
            target = next ?: return false
        }
    }
}
