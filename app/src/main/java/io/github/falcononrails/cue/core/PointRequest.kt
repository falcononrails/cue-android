package io.github.falcononrails.cue.core

enum class PointStyle { AUTO, CIRCLE, UNDERLINE }

/** Only an unqualified "show me" can also request opening visible content. */
internal data class PointRequest(
    val target: String,
    val inSettings: Boolean,
    val visibleOnly: Boolean,
    val style: PointStyle = PointStyle.AUTO,
    val showContent: Boolean = false,
) {
    val subject = uiSuffix.replace(target, "").trim().ifBlank { target }
    private val queries = listOf(target, subject).map(::key).filter { it.isNotBlank() }.distinct()

    /** Include disabled controls and text. Prefer their actual labels to a mention in a summary. */
    fun find(screen: UiSnapshot, resultsOnly: Boolean = false): UiNode? {
        var best: UiNode? = null
        var bestScore = 0.0
        for (node in screen.nodes) {
            if (node.packageName.isNotEmpty() && node.packageName != screen.packageName) continue
            if (resultsOnly && (!node.clickable || node.editable || node.isSearchField(false))) continue
            if (node.editable && node.isSearchField(false) && key(node.text) in queries && node.text != node.hintText) continue
            val labels = listOf(node.text, node.contentDescription, node.hintText)
            for (label in labels) {
                if (label.isBlank()) continue
                for (line in label.lineSequence()) {
                    val name = key(line)
                    if (name.isBlank()) continue
                    for ((index, query) in queries.withIndex()) {
                        val score = when {
                            query == name -> 1.0
                            query.length >= 4 && query.replace(" ", "") == name.replace(" ", "") -> 0.97
                            " $name ".contains(" $query ") -> 0.76 + 0.2 * query.length / name.length
                            !resultsOnly && query.length >= 5 && name.length >= 5 ->
                                FastPathRouter.similarity(query, name).takeIf { it >= 0.8 } ?: continue
                            else -> continue
                        } - index * 0.02 + (if (node.clickable || node.selected) 0.01 else 0.0) -
                            (if (label.contains('\n')) 0.03 else 0.0)
                        if (score > bestScore) {
                            best = node
                            bestScore = score
                        }
                    }
                }
            }
        }
        return best
    }

    companion object {
        private fun pattern(value: String) = Regex(value, RegexOption.IGNORE_CASE)

        private val prompt = pattern(
            """^(?:(?:tell|show) me where(?: is| are)?|where(?: on (?:the |this |my )?screen (?:is|are)|['’]s|s| (?:is|are)| (?:can|do|would) I| to| in (?:the )?settings (?:is|are))|how (?:can|do) I find) +""" +
                """(?:(?:I (?:can )?|to )?(?:go to )?(?:find|access|change|adjust|enable|disable|turn (?:on|off)|switch (?:on|off)|set up) +)?""",
        )
        private val show = pattern("""^(?:show(?: me)?|let me see|montre[- ]moi) +""")
        private val where = pattern("""^(?:où est|ou est|où se trouve|ou se trouve) +""")
        private val draw = pattern(
            """^(?:(?:draw a )?circle(?: around)?|highlight|underline|point (?:at|to|out)|entoure|surligne) +""",
        )
        private val article = pattern("""^(?:(?:the|my|le|la|les) +|l['’])?(?:setting for +)?""")
        private val screenScope = pattern(""" (?:on (?:this|the|my) screen|on screen|here)$""")
        private val settingsScope = pattern(""" (?:in|under) (?:(?:the|my|phone|system|android|device) +)*settings$| dans les param[eè]tres$""")
        private val uiSuffix = pattern(""" (?:icon|button|app|tab|setting|settings|option|toggle|switch|slider|menu|field|control)$""")
        private val end = pattern(""" (?:is(?: located)?|are(?: located)?|please)$""")
        private val acronym = pattern("""\b(?:[a-z][. ]+){1,5}[a-z]\b""")

        private fun joinLetters(text: String) = acronym.replace(text) { match -> match.value.filter(Char::isLetter) }
        private fun key(text: String) = joinLetters(FastPathRouter.normalize(text))

        fun parse(core: String): PointRequest? {
            val prefix = prompt.find(core) ?: where.find(core) ?: show.find(core) ?: draw.find(core) ?: return null
            var name = core.substring(prefix.range.last + 1).trim()
            // Speech can include both an inverted question and a trailing "is".
            name = end.replace(name, "")
            val onScreen = screenScope.containsMatchIn(name) || prefix.value.startsWith("where on ", true)
            val settings = settingsScope.containsMatchIn(name) || name.endsWith(" setting", true) ||
                prefix.value.contains("in settings", true) ||
                prefix.value.contains("in the settings", true)
            name = screenScope.replace(settingsScope.replace(name, ""), "")
            name = article.replace(end.replace(name, ""), "").trim()
            if (name.isEmpty()) return null
            val style = when {
                prefix.value.startsWith("underline", true) || prefix.value.startsWith("surligne", true) -> PointStyle.UNDERLINE
                prefix.value.contains("circle", true) || prefix.value.startsWith("entoure", true) -> PointStyle.CIRCLE
                else -> PointStyle.AUTO
            }
            val content = show.matches(prefix.value) && !settings && !onScreen && !uiSuffix.containsMatchIn(name) &&
                !name.startsWith("where ", true) && !name.startsWith("how ", true)
            return PointRequest(joinLetters(name), settings, onScreen || draw.containsMatchIn(core), style, content)
        }
    }
}
