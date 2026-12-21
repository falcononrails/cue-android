package com.skydive.pixel.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Deterministic zero-model command router.
 *
 * Handles ~80% of everyday phone commands straight from Android's Accessibility tree
 * in 10–50ms without waking the Gemma 4 Vision model on the Tensor G6 NPU.
 */
object FastPathRouter {

    private val stopKeywords = setOf(
        "stop", "cancel", "abort", "halt", "nevermind", "never mind",
        "arrete", "arrête", "annule", "annuler", "stoppe",
    )

    private val visionQuestionPrefixes = listOf(
        "what ", "what's ", "whats ", "which ", "who ", "where on ", "when ",
        "how much", "how many", "is there", "are there", "does it", "do they",
        "can you read", "read this", "read the", "summarize", "summarise",
        "describe", "explain", "translate", "compare", "find the cheapest",
        "find the best", "tell me", "check if", "look at",
        "quel ", "quelle ", "quels ", "quelles ", "combien", "est-ce que",
        "lis ", "resume", "decris", "traduis", "le moins cher",
    )

    private val visionKeywords = setOf(
        "cheapest", "expensive", "price", "prices", "rating", "reviews say",
        "ingredient", "ingredients", "calories", "vegan", "vegetarian", "gluten",
        "moins cher", "prix", "calor", "photo", "image", "picture", "color", "colour",
    )

    private val politePrefixes = listOf(
        "can you please ", "could you please ", "would you please ",
        "can you ", "could you ", "would you ", "please ",
        "peux-tu ", "peux tu ", "est-ce que tu peux ",
        "s'il te plait ", "s il te plait ",
    )

    private val actionStarters = listOf(
        "open ", "show ", "tap ", "click ", "press ", "select ",
        "scroll ", "swipe ", "go ", "type ", "write ", "search ",
        "circle ", "highlight ", "point ", "draw ", "set ",
        "launch ", "start ", "create ", "add ", "wake ",
        "where is ", "where's ", "wheres ", "where are ",
        "ouvre ", "clique ", "entoure ", "surligne ", "cherche ", "mets ", "regle ", "ou est ",
    )

    private val highlightPrefixes = listOf(
        "draw a circle around the ", "draw a circle around ",
        "circle around the ", "circle around ", "circle the ", "circle ",
        "highlight the ", "highlight ",
        "point to the ", "point to ", "point at the ", "point at ",
        "where is the ", "where is ", "where's the ", "where's ",
        "wheres the ", "wheres ", "where are the ", "where are ",
        "ou est le ", "ou est la ", "ou est l'", "ou est ",
        "entoure le ", "entoure la ", "entoure l'", "entoure ", "surligne ",
    )

    private val genericUiSuffixes = listOf(" icon", " button", " app", " tab", " setting", " settings", " option")

    private val ordinalMap = mapOf(
        "first" to 0, "1st" to 0, "premier" to 0, "premiere" to 0,
        "second" to 1, "2nd" to 1, "deuxieme" to 1,
        "third" to 2, "3rd" to 2, "troisieme" to 2,
        "fourth" to 3, "4th" to 3, "quatrieme" to 3,
        "fifth" to 4, "5th" to 4, "cinquieme" to 4,
    )

    fun route(
        rawCommand: String,
        snapshot: UiSnapshot,
        installedApps: List<AppEntry> = emptyList(),
    ): AgentAction {
        val cleaned = rawCommand.trim().trimEnd('.', '!', ',', '?')
        if (cleaned.isEmpty()) return AgentAction.EscalateToVision("Empty command")

        val core = stripPolitePrefix(cleaned).trim()
        if (core.isEmpty()) return AgentAction.EscalateToVision("Empty command")

        val norm = normalize(core)

        // 1. Immediate STOP / CANCEL
        if (isStopCommand(norm)) {
            return AgentAction.Stop
        }

        // 2. Circle / highlight without tapping
        matchHighlight(core, snapshot)?.let { return it }

        // 3. Alarm / timer intents (deterministic Clock intent, never guess icons)
        matchAlarmOrTimer(norm)?.let { return it }

        // 4. Instant on-device system queries (no model needed)
        matchSystemQuery(norm)?.let { return it }

        // 5. Visual Q&A -> go straight to Gemma 4 Vision on Tensor G6 NPU
        if (isVisualQuestion(rawCommand.trim(), core, norm)) {
            return AgentAction.EscalateToVision("Visual question requires Gemma 4 Vision")
        }

        // 6. System navigation
        matchNavigation(norm)?.let { return it }

        // 7. Scroll / swipe
        matchScroll(norm)?.let { return it }

        // 8. Type / search
        matchTypeOrSearch(core, norm, snapshot)?.let { return it }

        // 9. "open X" / "show me X" / "launch X" / "start X" / "ouvre X"
        val openTarget = extractPrefixedTarget(
            cleaned = core,
            prefixes = listOf(
                "open the ", "open ", "show me the ", "show me ", "show the ", "show ",
                "launch ", "start ", "go to ", "ouvre le ", "ouvre la ", "ouvre les ", "ouvre l'", "ouvre ",
            ),
        )
        if (openTarget != null) {
            val normTarget = normalize(openTarget)
            val explicitApp = normTarget.endsWith(" app") ||
                normTarget.endsWith(" application") ||
                normTarget.startsWith("app ")
            val cleanOpenTarget = when {
                normTarget.endsWith(" application") -> openTarget.dropLast(" application".length).trim()
                normTarget.endsWith(" app") -> openTarget.dropLast(" app".length).trim()
                normTarget.startsWith("app ") -> openTarget.drop("app ".length).trim()
                else -> openTarget
            }.ifBlank { openTarget }
            val onLauncher = snapshot.packageName.lowercase(Locale.ROOT).contains("launcher")

            if (explicitApp || onLauncher) {
                val appMatch = bestAppMatch(cleanOpenTarget, installedApps)
                if (appMatch != null && appMatch.score >= 0.72) {
                    return AgentAction.LaunchApp(appMatch.app.label, appMatch.app.packageName)
                }
                val nodeMatch = bestNodeMatch(cleanOpenTarget, snapshot.nodes, requireClickable = true)
                if (nodeMatch != null && nodeMatch.score >= 0.72) {
                    return AgentAction.TapNode(nodeMatch.node.id, nodeMatch.node.displayLabel())
                }
                matchOrdinalNode(cleanOpenTarget, snapshot)?.let { return it }
                return AgentAction.EscalateToVision("No confident UI node or app match for \"$openTarget\"")
            }

            // Inside an app: check visible screen nodes FIRST so "open photos" on a restaurant page taps the Photos tab!
            val nodeMatch = bestNodeMatch(openTarget, snapshot.nodes, requireClickable = true)
            if (nodeMatch != null && nodeMatch.score >= 0.85) {
                return AgentAction.TapNode(nodeMatch.node.id, nodeMatch.node.displayLabel())
            }
            // Otherwise check ordinal like "open the first restaurant"
            matchOrdinalNode(openTarget, snapshot)?.let { return it }
            // Otherwise check installed apps
            val appMatch = bestAppMatch(openTarget, installedApps)
            if (appMatch != null && appMatch.score >= 0.72) {
                return AgentAction.LaunchApp(appMatch.app.label, appMatch.app.packageName)
            }
            // Lower threshold fallback to visible node before escalating
            if (nodeMatch != null && nodeMatch.score >= 0.72) {
                return AgentAction.TapNode(nodeMatch.node.id, nodeMatch.node.displayLabel())
            }
            return AgentAction.EscalateToVision("No confident UI node or app match for \"$openTarget\"")
        }

        // 10. Explicit tap / click / press / select
        val tapTarget = extractPrefixedTarget(
            cleaned = core,
            prefixes = listOf("tap on the ", "tap on ", "tap the ", "tap ", "click on the ", "click on ", "click the ", "click ", "press the ", "press ", "select the ", "select ", "appuie sur ", "clique sur "),
        )
        if (tapTarget != null) {
            matchOrdinalNode(tapTarget, snapshot)?.let { return it }
            val nodeMatch = bestNodeMatch(tapTarget, snapshot.nodes, requireClickable = false)
            if (nodeMatch != null && nodeMatch.score >= 0.65) {
                return AgentAction.TapNode(nodeMatch.node.id, nodeMatch.node.displayLabel())
            }
            return AgentAction.EscalateToVision("Could not find \"$tapTarget\" in UI tree")
        }

        // 11. Bare short command like "photos", "menu", "reviews", "first result"
        if (norm.split(' ').size <= 3) {
            matchOrdinalNode(norm, snapshot)?.let { return it }
            val nodeMatch = bestNodeMatch(core, snapshot.nodes, requireClickable = true)
            if (nodeMatch != null && nodeMatch.score >= 0.84) {
                return AgentAction.TapNode(nodeMatch.node.id, nodeMatch.node.displayLabel())
            }
        }

        // 12. Multi-step or ambiguous command -> escalate to Gemma 4 Tensor G6 NPU
        return AgentAction.EscalateToVision("No deterministic fast-path match for \"$core\"")
    }

    fun isStopCommand(raw: String): Boolean {
        val norm = normalize(raw)
        if (norm in stopKeywords) return true
        val words = norm.split(' ').filter { it.isNotBlank() }
        return words.size <= 3 && words.any { it in setOf("stop", "cancel", "abort", "arrete", "annule") }
    }

    fun isVisualQuestionCommand(rawCommand: String): Boolean {
        val trimmed = rawCommand.trim()
        val cleaned = trimmed.trimEnd('.', '!', ',', '?')
        val core = stripPolitePrefix(cleaned).trim()
        val norm = normalize(core)
        return isVisualQuestion(trimmed, core, norm)
    }

    private val multiStepMarkers = listOf(
        " and then ", " then ", " and ", " after that ",
        " et puis ", " puis ", " ensuite ", " et ",
    )

    fun isMultiStepGoal(rawCommand: String): Boolean {
        val norm = " ${normalize(rawCommand)} "
        return multiStepMarkers.any { norm.contains(it) }
    }

    private fun stripPolitePrefix(cleaned: String): String {
        val lower = cleaned.lowercase(Locale.ROOT)
        for (prefix in politePrefixes) {
            if (lower.startsWith(prefix)) {
                return cleaned.drop(prefix.length)
            }
        }
        return cleaned
    }

    private fun matchHighlight(core: String, snapshot: UiSnapshot): AgentAction? {
        val target = extractPrefixedTarget(core, highlightPrefixes) ?: return null
        val targetLower = target.lowercase(Locale.ROOT)
        val stripped = genericUiSuffixes.fold(targetLower) { acc, suffix ->
            if (acc.endsWith(suffix)) acc.removeSuffix(suffix).trim() else acc
        }.trim()
        val queries = if (stripped.isNotBlank() && stripped != targetLower) {
            listOf(target, stripped)
        } else {
            listOf(target)
        }
        val best = queries
            .mapNotNull { bestNodeMatch(it, snapshot.nodes, requireClickable = false) }
            .maxByOrNull { it.score }
        return if (best != null && best.score >= 0.65) {
            AgentAction.HighlightNode(best.node.id, best.node.displayLabel())
        } else {
            AgentAction.EscalateToVision("Circle/highlight \"$target\" on screen")
        }
    }

    private fun matchAlarmOrTimer(norm: String): AgentAction? {
        val alarmPhrases = listOf(
            "set up an alarm", "set an alarm", "set alarm", "create an alarm",
            "new alarm", "add an alarm", "wake me up",
            "mets une alarme", "regle une alarme", "ajouter une alarme",
        )
        if (alarmPhrases.any { norm.contains(it) }) {
            val timeRegex = Regex("""(\d{1,2})(?::(\d{2})|\s+h\s*(\d{2})?|\s*(\d{2}))?\s*(am|pm|a m|p m)?""")
            val match = timeRegex.find(norm)
            if (match != null) {
                var hour = match.groupValues[1].toIntOrNull()
                val minute = match.groupValues[2].toIntOrNull()
                    ?: match.groupValues[3].toIntOrNull()
                    ?: match.groupValues[4].toIntOrNull()
                    ?: 0
                val meridiem = match.groupValues[5].replace(" ", "")
                if (hour != null) {
                    if (meridiem == "pm" && hour in 1..11) hour += 12
                    if (meridiem == "am" && hour == 12) hour = 0
                    if (hour in 0..23 && minute in 0..59) {
                        return AgentAction.SetAlarm(hour = hour, minute = minute)
                    }
                }
            }
            return AgentAction.SetAlarm()
        }

        val timerPhrases = listOf(
            "set a timer", "set timer", "start a timer", "start timer",
            "timer for", "mets un minuteur", "minuteur de",
        )
        if (timerPhrases.any { norm.contains(it) }) {
            val durRegex = Regex("""(\d+)\s*(hour|hours|hr|hrs|heure|heures|minute|minutes|min|mins|second|seconds|sec|secs|seconde|secondes)""")
            val match = durRegex.find(norm)
            val totalSeconds = match?.let { m ->
                val value = m.groupValues[1].toIntOrNull() ?: return@let null
                val unit = m.groupValues[2]
                when {
                    unit.startsWith("h") -> value * 3600
                    unit.startsWith("min") -> value * 60
                    else -> value
                }
            }
            return AgentAction.SetTimer(seconds = totalSeconds)
        }
        return null
    }

    private fun isVisualQuestion(rawOriginal: String, core: String, norm: String): Boolean {
        if (actionStarters.any { norm.startsWith(it) }) return false
        if (matchAlarmOrTimer(norm) != null) return false
        if (rawOriginal.contains('?') || core.contains('?')) return true
        if (visionQuestionPrefixes.any { norm.startsWith(it) }) return true
        if (visionKeywords.any { norm.contains(it) }) return true
        return false
    }

    private fun matchSystemQuery(norm: String): AgentAction.SystemQuery? {
        val isOpenOrTap = norm.startsWith("open ") || norm.startsWith("tap ") ||
            norm.startsWith("click ") || norm.startsWith("ouvre ") || norm.startsWith("clique ")
        if (isOpenOrTap) return null

        val androidPhrases = listOf(
            "android version", "version android", "version d'android",
            "what android", "which android", "os version",
        )
        if (androidPhrases.any { norm.contains(it) }) {
            return AgentAction.SystemQuery(SystemQueryKind.ANDROID_VERSION)
        }

        val batteryPhrases = listOf(
            "battery level", "battery percentage", "battery percent",
            "how much battery", "my battery", "the battery",
            "niveau de batterie", "pourcentage de batterie", "combien de batterie",
        )
        if (norm == "battery" || norm == "batterie" || batteryPhrases.any { norm.contains(it) }) {
            return AgentAction.SystemQuery(SystemQueryKind.BATTERY)
        }

        val timePhrases = listOf(
            "what time", "current time", "time is it", "quelle heure", "l'heure",
        )
        if (timePhrases.any { norm.contains(it) }) {
            return AgentAction.SystemQuery(SystemQueryKind.TIME)
        }

        val datePhrases = listOf(
            "what's the date", "whats the date", "what is the date", "what date",
            "what day is it", "today's date", "todays date", "quelle date", "quel jour",
        )
        if (datePhrases.any { norm.contains(it) }) {
            return AgentAction.SystemQuery(SystemQueryKind.DATE)
        }

        return null
    }

    private fun matchNavigation(norm: String): AgentAction? = when (norm) {
        "home", "go home", "go to home", "home screen", "accueil", "retour accueil" ->
            AgentAction.Navigate(NavigateTarget.HOME)
        "back", "go back", "previous", "retour", "reviens" ->
            AgentAction.Navigate(NavigateTarget.BACK)
        "recents", "recent apps", "app switcher", "overview", "applications recentes" ->
            AgentAction.Navigate(NavigateTarget.RECENTS)
        "notifications", "open notifications", "show notifications", "notification shade" ->
            AgentAction.Navigate(NavigateTarget.NOTIFICATIONS)
        "quick settings", "open quick settings", "control center" ->
            AgentAction.Navigate(NavigateTarget.QUICK_SETTINGS)
        else -> null
    }

    private fun matchScroll(norm: String): AgentAction? = when {
        norm in setOf("scroll down", "page down", "down", "descends", "defiler vers le bas") ->
            AgentAction.Scroll(ScrollDirection.DOWN)
        norm in setOf("scroll up", "page up", "up", "remonte", "monte", "defiler vers le haut") ->
            AgentAction.Scroll(ScrollDirection.UP)
        norm in setOf("scroll right", "swipe left", "next page", "page suivante", "droite") ->
            AgentAction.Scroll(ScrollDirection.RIGHT)
        norm in setOf("scroll left", "swipe right", "previous page", "page precedente", "gauche") ->
            AgentAction.Scroll(ScrollDirection.LEFT)
        else -> null
    }

    private fun matchTypeOrSearch(raw: String, norm: String, snapshot: UiSnapshot): AgentAction? {
        val searchTarget = extractPrefixedTarget(
            cleaned = raw,
            prefixes = listOf("search for ", "search ", "look up ", "find ", "cherche ", "recherche "),
        )
        if (searchTarget != null && !norm.startsWith("find the cheapest") && !norm.startsWith("find the best")) {
            val searchNode = snapshot.nodes.firstOrNull { node ->
                node.editable && (
                    normalize(node.searchableText()).contains("search") ||
                        normalize(node.viewId).contains("search")
                    )
            } ?: snapshot.nodes.firstOrNull { node ->
                node.clickable && (
                    normalize(node.searchableText()).contains("search") ||
                        normalize(node.viewId).contains("search")
                    )
            } ?: snapshot.nodes.firstOrNull { it.editable }

            return if (searchNode != null) {
                AgentAction.TypeText(text = searchTarget, nodeId = searchNode.id, submit = true)
            } else {
                null // Let Gemma 4 Vision locate the search bar
            }
        }

        val typeTarget = extractPrefixedTarget(
            cleaned = raw,
            prefixes = listOf("type ", "write ", "enter ", "input ", "tape ", "ecris "),
        )
        if (typeTarget != null) {
            val editableNode = snapshot.nodes.firstOrNull { it.editable }
            return if (editableNode != null) {
                AgentAction.TypeText(text = typeTarget, nodeId = editableNode.id, submit = false)
            } else {
                AgentAction.EscalateToVision("No editable text field found for typing")
            }
        }

        return null
    }

    private val ordinalFillerTokens = setOf(
        "the", "one", "item", "result", "option", "button", "tab", "card",
        "le", "la", "les", "un", "une", "resultat", "option", "bouton",
    )

    private fun matchOrdinalNode(target: String, snapshot: UiSnapshot): AgentAction? {
        val norm = normalize(target)
        val tokens = norm.split(' ').filter { it.isNotBlank() }
        val ordIndex = tokens.firstNotNullOfOrNull { ordinalMap[it] } ?: return null
        val nounTokens = tokens.filter { it !in ordinalMap.keys && it !in ordinalFillerTokens }
        val minY = (snapshot.screenHeight * 0.12f).toInt()
        val maxY = (snapshot.screenHeight * 0.92f).toInt()
        val allClickable = snapshot.nodes
            .filter { node ->
                node.clickable &&
                    node.enabled &&
                    node.displayLabel().length >= 2 &&
                    node.centerY() in minY.toFloat()..maxY.toFloat() &&
                    node.height() >= 48
            }
            .sortedWith(compareBy({ it.boundsTop / 40 }, { it.boundsLeft }))

        // 1. Prefer clickable nodes matching the noun hint (e.g. "second ramen").
        val nounMatches = if (nounTokens.isNotEmpty()) {
            allClickable.filter { node ->
                val labelNorm = normalize(node.displayLabel())
                nounTokens.any { noun -> labelNorm.contains(noun) }
            }
        } else {
            emptyList()
        }
        // 2. Otherwise prefer content-area cards (tall rows/cards) over compact tabs/chips.
        val candidates = when {
            nounMatches.isNotEmpty() -> nounMatches
            else -> allClickable.filter { it.height() >= 120 }.ifEmpty { allClickable }
        }
        val chosen = candidates.getOrNull(ordIndex) ?: return null
        return AgentAction.TapNode(chosen.id, chosen.displayLabel())
    }

    private data class ScoredNode(val node: UiNode, val score: Double)
    private data class ScoredApp(val app: AppEntry, val score: Double)

    private fun bestNodeMatch(
        query: String,
        nodes: List<UiNode>,
        requireClickable: Boolean,
    ): ScoredNode? {
        val qNorm = normalize(query)
        if (qNorm.isBlank()) return null

        var best: ScoredNode? = null
        for (node in nodes) {
            if (!node.enabled) continue
            if (requireClickable && !node.clickable && !node.editable) continue
            val label = node.displayLabel()
            if (label.isBlank()) continue
            val desc = node.contentDescription
            val textScore = similarity(qNorm, normalize(node.text))
            val descScore = similarity(qNorm, normalize(desc))
            val labelScore = similarity(qNorm, normalize(label))
            var score = max(max(textScore, descScore), labelScore)
            if (node.clickable) score = (score + 0.03).coerceAtMost(1.0)
            if (best == null || score > best.score) {
                best = ScoredNode(node, score)
            }
        }
        return best
    }

    private fun bestAppMatch(query: String, apps: List<AppEntry>): ScoredApp? {
        val qNorm = normalize(query)
        if (qNorm.isBlank()) return null
        val qWithoutGoogle = qNorm.removePrefix("google ").trim()
        val queries = if (qWithoutGoogle != qNorm && qWithoutGoogle.isNotBlank()) {
            listOf(qNorm, qWithoutGoogle)
        } else {
            listOf(qNorm)
        }

        var best: ScoredApp? = null
        for (app in apps) {
            val candidates = listOf(app.label) + app.aliases
            val score = queries.maxOf { q ->
                candidates.maxOfOrNull { similarity(q, normalize(it)) } ?: 0.0
            }
            if (best == null || score > best.score) {
                best = ScoredApp(app, score)
            }
        }
        return best
    }

    private fun extractPrefixedTarget(cleaned: String, prefixes: List<String>): String? {
        val lower = normalize(cleaned)
        for (prefix in prefixes) {
            val pNorm = normalize(prefix)
            if (lower.startsWith("$pNorm ")) {
                val rawTarget = cleaned.drop(prefix.length).trim()
                if (rawTarget.isNotEmpty()) return rawTarget
            }
        }
        return null
    }

    internal fun similarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0

        val aTokens = a.split(' ').filter { it.isNotBlank() }.toSet()
        val bTokens = b.split(' ').filter { it.isNotBlank() }.toSet()
        if (aTokens.isNotEmpty() && bTokens.isNotEmpty()) {
            // Exact phrase contained as whole token sequence
            if (Regex("""(?<![a-z0-9])${Regex.escape(a)}(?![a-z0-9])""").containsMatchIn(b)) {
                val ratio = a.length.toDouble() / b.length.toDouble()
                return (0.76 + 0.22 * ratio).coerceAtMost(0.98)
            }
            val overlap = aTokens.intersect(bTokens).size.toDouble()
            if (overlap > 0.0) {
                val dice = (2.0 * overlap) / (aTokens.size + bTokens.size)
                val recall = overlap / aTokens.size
                return (0.6 * dice + 0.4 * recall).coerceAtMost(0.95)
            }
        }

        // Character-level Levenshtein fallback for voice typos ("phots" -> "photos")
        val maxLen = max(a.length, b.length)
        if (maxLen > 32) return 0.0
        val dist = levenshtein(a, b)
        return (1.0 - dist.toDouble() / maxLen.toDouble()).coerceAtLeast(0.0)
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    internal fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .replace(Regex("""[^\p{Alnum}\s']"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}
