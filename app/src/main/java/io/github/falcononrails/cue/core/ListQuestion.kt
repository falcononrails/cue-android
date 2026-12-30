package io.github.falcononrails.cue.core

/** A list question can read a matching card, but can't select it, save it or submit a search. */
internal object ListQuestion {
    private val screenOnly = Regex(
        """\b(?:this screen|on screen|on the screen|visible|here|this page|this list|without scrolling|don't scroll|do not scroll|ici|cet ecran|sans defiler)\b""",
    )
    private val named = Regex(
        """(?:^| )(?i:in|for|at|about|of|à|pour|de) (\p{Lu}[\p{L}\p{M}'’-]+(?: [\p{Lu}\d][\p{L}\p{M}\d'’-]*){0,4})[?.! ]*$""",
    )

    fun visibleOnly(goal: String) = screenOnly.containsMatchIn(FastPathRouter.normalize(goal))

    fun eligible(goal: String, screen: UiSnapshot): Boolean {
        if (visibleOnly(goal)) return false
        val list = screen.verticalList() ?: return false
        return rows(screen, list).size >= 2
    }

    // Speech often preserves proper names. Let the language model handle other word orders.
    fun namedSubject(goal: String): String? = named.find(goal)?.groupValues?.get(1)

    // A generic noun like "train" isn't a named entry. Allow capitalization added by
    // the model, while still requiring the original words to occur in the question.
    fun suggestedSubject(reply: String, goal: String): String? {
        val name = AppSearch.spokenQuery(reply, goal) ?: return null
        if (name.length < 2 || name.equals(goal.trimEnd('?', '.', '!'), true)) return null
        return name.takeIf { reply.any(Char::isUpperCase) || name.any(Char::isUpperCase) ||
            name.none(Char::isLowerCase) }
    }

    /** Give the user a way forward on a miss. Adding an entry needs its own request. */
    fun addControl(screen: UiSnapshot): UiNode? = screen.nodes.singleOrNull { node ->
        val label = node.displayLabel()
        node.packageName == screen.packageName && node.clickable && node.enabled && !node.editable &&
            node.className.endsWith("FloatingActionButton") && label.length in 4..64 &&
            (label.startsWith("Add ", true) || label.startsWith("Ajouter ", true)) &&
            SafetyGuard.evaluate(AgentAction.TapNode(node.id, label), screen).verdict == SafetyVerdict.ALLOW
    }

    private fun rows(screen: UiSnapshot, list: UiNode): Map<List<Int>, List<UiNode>> =
        screen.nodes.filter { node ->
            node.packageName == screen.packageName && !node.editable && !node.scrollable &&
                (node.clickDepth ?: 0) > list.path.size && node.path.take(list.path.size) == list.path &&
                node.displayLabel().isNotBlank()
        }.groupBy { it.path.take(checkNotNull(it.clickDepth)) }

    // Don't borrow values from adjacent cards, even when the name is the last line on the screen.
    fun find(subject: String, screen: UiSnapshot): UiNode? {
        val list = screen.verticalList() ?: return null
        val key = FastPathRouter.normalize(subject)
        if (key.isEmpty()) return null
        return rows(screen, list).values.mapNotNull { row ->
            row.firstOrNull { node ->
                node.displayLabel().lineSequence().any { FastPathRouter.normalize(it) == key }
            }
        }.singleOrNull()
    }

    fun evidence(found: Location.Found): String? {
        val list = found.screen.verticalList() ?: return null
        val depth = found.node.clickDepth ?: return null
        val row = rows(found.screen, list)[found.node.path.take(depth)] ?: return null
        val labels = row.flatMap { node ->
            listOf(node.text, node.contentDescription).filter { it.isNotBlank() }.distinct()
        }.distinct()
        return labels.joinToString(" | ") { it.take(160) }.take(700)
            .takeIf { labels.size > 1 || it.contains('\n') }
    }
}
