package io.github.falcononrails.cue.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Routes commands without running a model. Screen and app lookups are demand-driven. */
object FastPathRouter {

    private val stopKeywords = setOf(
        "stop", "cancel", "abort", "halt", "nevermind", "never mind",
        "arrete", "arrête", "annule", "annuler", "stoppe",
    )

    private val visionQuestionPrefixes = listOf(
        "what ", "what's ", "whats ", "which ", "who ", "where on ", "when ",
        "how ", "is ", "are ", "does it", "do they",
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

    // Strip fillers only at the start. Preserve text dictated after "type" or "search".
    private val spokenLeadIn = Regex(
        """^(?:(?:m{2,}|h+m+|u+h+|u+m+|euh+|hey|please|(?:can|could|would) you|peux[- ]tu|est-ce que tu peux|s[' ]il te pla[iî]t)[\s,.:!?…-]+)+""",
        RegexOption.IGNORE_CASE,
    )
    private val moreRequest = Regex("""^(?:show (?:me )?more|(?:scroll|swipe)(?: down)?(?: and)? (?:show (?:me )?|for |to see )?more|montre[- ]moi (?:la suite|plus))(?: |$)""")
    private val scrollRequest = Regex("""^(scroll|swipe)(?: (?:to the )?(up|down|left|right|horizontally|sideways))?(?: again| once more| a bit| a little)?(?: please)?$""")
    private val correction = Regex(
        """^(?:(?:no|sorry)[, .!]+(?:\w+[.!] +)?)?i meant[ ,]+(?=(?:tap|click|open|show|highlight|circle) )""",
        RegexOption.IGNORE_CASE,
    )

    private val actionStarters = listOf(
        "open ", "show ", "tap ", "click ", "press ", "select ",
        "scroll ", "swipe ", "go ", "type ", "write ", "search ",
        "circle ", "highlight ", "point ", "draw ", "set ",
        "launch ", "start ", "create ", "add ", "wake ",
        "where is ", "where's ", "wheres ", "where are ",
        "ouvre ", "clique ", "entoure ", "surligne ", "cherche ", "mets ", "regle ", "ou est ",
    )

    internal val ordinalMap = mapOf(
        "first" to 0, "1st" to 0, "premier" to 0, "premiere" to 0,
        "second" to 1, "2nd" to 1, "deuxieme" to 1,
        "third" to 2, "3rd" to 2, "troisieme" to 2,
        "fourth" to 3, "4th" to 3, "quatrieme" to 3,
        "fifth" to 4, "5th" to 4, "cinquieme" to 4,
        "sixth" to 5, "6th" to 5, "seventh" to 6, "7th" to 6,
        "eighth" to 7, "8th" to 7, "ninth" to 8, "9th" to 8, "tenth" to 9, "10th" to 9,
    )

    fun route(
        rawCommand: String,
        snapshot: UiSnapshot,
        installedApps: List<AppEntry> = emptyList(),
    ): AgentAction = route(rawCommand, { snapshot }, { installedApps })

    fun route(
        rawCommand: String,
        readScreen: () -> UiSnapshot,
        listApps: () -> List<AppEntry>,
    ): AgentAction {
        val snapshot by lazy(LazyThreadSafetyMode.NONE, readScreen)
        val installedApps by lazy(LazyThreadSafetyMode.NONE, listApps)
        val cleaned = rawCommand.trim().trimEnd('.', '!', ',', '?')
        if (cleaned.isEmpty()) return AgentAction.EscalateToVision("Empty command")

        val core = stripPolitePrefix(cleaned).trim()
        if (core.isEmpty()) return AgentAction.EscalateToVision("Empty command")

        val norm = normalize(core)

        // A control may itself be named Stop or Cancel. Pointing must never activate it.
        matchScroll(norm)?.let { return it }
        PointRequest.parse(core)?.let { request ->
            if (request.showContent) ContentTarget.resolve(request.subject, snapshot)?.let { return it }
            val node = request.find(snapshot)
            if (node != null) {
                if (request.showContent && ContentTarget.unrelatedAction(normalize(request.subject), normalize(node.displayLabel()))) {
                    return AgentAction.Answer("I only found “${node.displayLabel()}”.")
                }
                return AgentAction.HighlightNode(node.id, node.displayLabel())
            }
            return AgentAction.EscalateToVision("Locate ${request.target}")
        }
        if (isNormalizedStop(norm)) return AgentAction.Stop

        // 3. Alarm / timer intents (deterministic Clock intent, never guess icons)
        matchAlarmOrTimer(norm)?.let { return it }

        // 4. Instant on-device system queries (no model needed)
        matchSystemQuery(norm)?.let { return it }

        // 5. Visual Q&A -> go straight to vision
        if (isVisualQuestion(rawCommand.trim(), core, norm)) {
            return AgentAction.EscalateToVision("Visual question requires Gemma 4 Vision")
        }

        // 6. System navigation
        matchNavigation(norm)?.let { return it }

        // 8. Type / search
        if (typePrefixes.any { norm.startsWith(it) }) {
            matchTypeOrSearch(core, norm, snapshot)?.let { return it }
        }

        // Opening and pointing have distinct permissions.
        val openTarget = extractPrefixedTarget(
            cleaned = core,
            prefixes = listOf(
                "open the ", "open ",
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
            if (explicitApp || snapshot.packageName.contains("launcher", ignoreCase = true)) {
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

            ContentTarget.resolve(openTarget, snapshot)?.let { return it }
            matchOrdinalNode(openTarget, snapshot)?.let { return it }
            val nodeMatch = bestNodeMatch(openTarget, snapshot.nodes, requireClickable = true)
            if (nodeMatch != null && nodeMatch.score >= 0.85) {
                return nodeMatch.node.tapFor(openTarget)
            }
            // Otherwise check installed apps
            val appMatch = bestAppMatch(openTarget, installedApps)
            if (appMatch != null && appMatch.score >= 0.72) {
                return AgentAction.LaunchApp(appMatch.app.label, appMatch.app.packageName)
            }
            // Lower threshold fallback to visible node before escalating
            if (nodeMatch != null && nodeMatch.score >= 0.72) {
                return nodeMatch.node.tapFor(openTarget)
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
            ContentTarget.resolve(tapTarget, snapshot)?.let { return it }
            val nodeMatch = bestNodeMatch(tapTarget, snapshot.nodes, requireClickable = false)
            if (nodeMatch != null && nodeMatch.score >= 0.65) {
                return nodeMatch.node.tapFor(tapTarget)
            }
            return AgentAction.EscalateToVision("Could not find \"$tapTarget\" in UI tree")
        }

        // 11. Bare short command like "photos", "menu", "reviews", "first result"
        if (norm.split(' ').size <= 3) {
            matchOrdinalNode(norm, snapshot)?.let { return it }
            val nodeMatch = bestNodeMatch(core, snapshot.nodes, requireClickable = true)
            if (nodeMatch != null && nodeMatch.score >= 0.84) {
                return nodeMatch.node.tapFor(core)
            }
        }

        // 12. Multi-step or ambiguous command -> escalate to vision
        return AgentAction.EscalateToVision("No deterministic fast-path match for \"$core\"")
    }

    private val typePrefixes = listOf(
        "type ", "write ", "enter ", "input ", "tape ", "ecris ",
        "search ", "look up ", "find ", "cherche ", "recherche ",
    )

    fun isStopCommand(raw: String): Boolean = isNormalizedStop(normalize(raw)) && !isHighlightCommand(raw)

    private fun isNormalizedStop(norm: String): Boolean {
        if (norm in stopKeywords) return true
        val words = norm.split(' ').filter { it.isNotBlank() }
        return words.size <= 3 && words.any { it in stopKeywords }
    }

    fun isVisualQuestionCommand(rawCommand: String): Boolean {
        val trimmed = rawCommand.trim()
        val cleaned = trimmed.trimEnd('.', '!', ',', '?')
        val core = stripPolitePrefix(cleaned).trim()
        val norm = normalize(core)
        return isVisualQuestion(trimmed, core, norm)
    }

    // Speech recognition can drop punctuation on short requests.
    fun isUnresolvedPhrase(raw: String): Boolean {
        val norm = normalize(stripPolitePrefix(raw.trim()))
        return actionStarters.none { norm.startsWith(it) } && typePrefixes.none { norm.startsWith(it) }
    }

    private val multiStepMarkers = listOf(
        " and then ", " then ", " and ", " after that ",
        " et puis ", " puis ", " ensuite ", " et ",
    )

    fun isMultiStepGoal(rawCommand: String): Boolean {
        val norm = " ${normalize(rawCommand)} "
        return multiStepMarkers.any { norm.contains(it) }
    }

    internal fun stripPolitePrefix(cleaned: String): String =
        correction.replaceFirst(spokenLeadIn.replaceFirst(cleaned, ""), "")

    internal fun pointRequest(raw: String): PointRequest? {
        val core = stripPolitePrefix(raw.trim().trimEnd('.', '!', ',', '?')).trim()
        if (moreRequest.containsMatchIn(normalize(core))) return null
        return PointRequest.parse(core)
    }

    fun highlightTarget(raw: String): String? = pointRequest(raw)?.target

    fun isHighlightCommand(raw: String): Boolean = pointRequest(raw) != null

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
        if (PointRequest.parse(core) != null || matchScroll(norm) != null) return false
        if (actionStarters.any { norm.startsWith(it) }) return false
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

        if (norm in setOf(
            "what time", "current time", "time is it", "what time is it", "what time is it now",
            "what time is it right now", "what is the current time", "what's the current time",
            "tell me the time", "quelle heure", "l'heure", "quelle heure est il", "quelle heure il est",
        )) {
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
        "notifications", "open notifications", "pull down notifications", "notification shade" ->
            AgentAction.Navigate(NavigateTarget.NOTIFICATIONS)
        "quick settings", "open quick settings", "control center" ->
            AgentAction.Navigate(NavigateTarget.QUICK_SETTINGS)
        else -> null
    }

    internal fun matchScroll(norm: String): AgentAction.Scroll? = when {
        moreRequest.containsMatchIn(norm) -> AgentAction.Scroll(ScrollDirection.DOWN, advanceList = !norm.startsWith("scroll down"))
        norm in setOf("page down", "down", "descends", "defiler vers le bas") ->
            AgentAction.Scroll(ScrollDirection.DOWN)
        norm in setOf("page up", "scroll back up", "up", "remonte", "monte", "defiler vers le haut") ->
            AgentAction.Scroll(ScrollDirection.UP)
        norm in setOf("next page", "page suivante", "droite") ->
            AgentAction.Scroll(ScrollDirection.RIGHT)
        norm in setOf("previous page", "page precedente", "gauche") ->
            AgentAction.Scroll(ScrollDirection.LEFT)
        else -> scrollRequest.matchEntire(norm)?.let {
            val direction = when (it.groupValues[2]) {
                "horizontally", "sideways" -> ScrollDirection.RIGHT
                "left" -> if (it.groupValues[1] == "swipe") ScrollDirection.RIGHT else ScrollDirection.LEFT
                "right" -> if (it.groupValues[1] == "swipe") ScrollDirection.LEFT else ScrollDirection.RIGHT
                "up" -> if (it.groupValues[1] == "swipe") ScrollDirection.DOWN else ScrollDirection.UP
                "down" -> if (it.groupValues[1] == "swipe") ScrollDirection.UP else ScrollDirection.DOWN
                else -> ScrollDirection.DOWN
            }
            AgentAction.Scroll(direction)
        }
    }

    private fun matchTypeOrSearch(raw: String, norm: String, snapshot: UiSnapshot): AgentAction? {
        val searchTarget = extractPrefixedTarget(
            cleaned = raw,
            prefixes = listOf("search for ", "search ", "look up ", "find ", "cherche ", "recherche "),
        )
        if (searchTarget != null && !norm.startsWith("find the cheapest") && !norm.startsWith("find the best")) {
            val searchNode = snapshot.nodes.firstOrNull { node ->
                node.enabled && node.editable && node.isSearchField()
            } ?: snapshot.nodes.firstOrNull { node ->
                node.enabled && node.clickable && node.isSearchField()
            }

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
            val editableNode = snapshot.nodes.firstOrNull { it.enabled && it.editable }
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

    internal fun matchOrdinalNode(target: String, snapshot: UiSnapshot): AgentAction.TapNode? {
        val norm = ContentTarget.mediaKey(target)
        val tokens = norm.split(' ').filter { it.isNotBlank() }
        val ordIndex = tokens.firstNotNullOfOrNull { ordinalMap[it] } ?: return null
        val nounTokens = tokens.filter { it !in ordinalMap.keys && it !in ordinalFillerTokens }
        val minY = (snapshot.screenHeight * 0.12f).toInt()
        val maxY = (snapshot.screenHeight * 0.92f).toInt()
        val allClickable = snapshot.nodes
            .filter { node ->
                node.clickable && !node.editable && !node.checkable &&
                    (node.packageName.isEmpty() || node.packageName == snapshot.packageName) &&
                    node.enabled &&
                    node.displayLabel().length >= 2 &&
                    node.centerY() in minY.toFloat()..maxY.toFloat() &&
                    node.height() >= 48
            }
            .sortedWith(compareBy({ it.boundsTop / 40 }, { it.boundsLeft }))

        // All the requested words must match. A button containing one of them
        // isn't the first picture, even when it comes before every picture.
        val nounMatches = allClickable.filter { node ->
            val words = ContentTarget.mediaKey(node.displayLabel()).split(' ')
            nounTokens.all { it in words }
        }
        val candidates = when {
            nounTokens.isNotEmpty() && nounMatches.isNotEmpty() -> nounMatches
            nounTokens.size > 1 || "photo" in nounTokens -> return null
            else -> {
                // A missing noun is only safe to infer from repeated content cards.
                val cards = allClickable.filter { it.height() >= 120 && it.width() >= snapshot.screenWidth / 4 }
                if (nounTokens.isEmpty()) cards.ifEmpty { allClickable }
                else cards.filter { card -> cards.any { it.id != card.id && it.className == card.className &&
                    it.width() == card.width() && it.height() == card.height() } }
            }
        }
        val chosen = candidates.distinctBy { it.actionKey() }.getOrNull(ordIndex) ?: return null
        return AgentAction.TapNode(chosen.id, chosen.displayLabel())
    }

    private fun UiNode.tapFor(subject: String): AgentAction {
        val label = displayLabel()
        if (ContentTarget.unrelatedAction(normalize(subject), normalize(label))) {
            return AgentAction.Answer("I only found “$label”.")
        }
        return AgentAction.TapNode(id, label)
    }

    private data class ScoredNode(val node: UiNode, val score: Double)
    private data class ScoredApp(val app: AppEntry, val score: Double)

    private fun bestNodeMatch(
        query: String,
        nodes: List<UiNode>,
        requireClickable: Boolean,
    ): ScoredNode? = bestNodeMatch(listOf(query), nodes, requireClickable)

    private fun bestNodeMatch(queries: List<String>, nodes: List<UiNode>, requireClickable: Boolean): ScoredNode? {
        val normalized = queries.map(::normalize).filter(String::isNotBlank)
        if (normalized.isEmpty()) return null

        var best: ScoredNode? = null
        for (node in nodes) {
            if (!node.enabled) continue
            if (requireClickable && !node.clickable && !node.editable) continue
            val label = node.displayLabel()
            if (label.isBlank()) continue
            val primary = normalize(label)
            val desc = if (node.contentDescription != label) normalize(node.contentDescription) else ""
            var score = normalized.maxOf { max(similarity(it, primary), similarity(it, desc)) }
            if (node.clickable) score = (score + 0.03).coerceAtMost(1.0)
            if (score == 1.0) return ScoredNode(node, score)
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
        exactApp(query, apps)?.let { return ScoredApp(it, 1.0) }
        for (app in apps) {
            val score = queries.maxOf { q -> app.normalizedNames.maxOf { similarity(q, it) } }
            if (best == null || score > best.score) {
                best = ScoredApp(app, score)
            }
        }
        return best
    }

    internal fun exactApp(query: String, apps: List<AppEntry>): AppEntry? {
        val name = normalize(query)
        if (name.isBlank()) return null
        val matches = apps.filter { name in it.normalizedNames }
        if (matches.size < 2) return matches.singleOrNull()
        val byLabel = matches.filter { normalize(it.label) == name }
        // Some phones keep a bundled player alongside a user-installed copy.
        val pool = byLabel.ifEmpty { matches }
        return pool.singleOrNull() ?: pool.singleOrNull { !it.preinstalled }
    }

    fun resolveApp(query: String, apps: List<AppEntry>): AppEntry? =
        bestAppMatch(query, apps)?.takeIf { it.score >= 0.70 }?.app

    private fun extractPrefixedTarget(cleaned: String, prefixes: List<String>): String? {
        val lower = normalize(cleaned)
        for (prefix in prefixes) {
            if (lower.startsWith(prefix)) {
                val rawTarget = cleaned.drop(prefix.length).trim()
                if (rawTarget.isNotEmpty()) return rawTarget
            }
        }
        return null
    }

    internal fun similarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0

        // Both inputs are normalized. Avoid compiling a regex and building sets for every candidate.
        if (b.contains(a) && " $b ".contains(" $a ")) {
            val ratio = a.length.toDouble() / b.length
            return (0.76 + 0.22 * ratio).coerceAtMost(0.98)
        }
        if (' ' in a) {
            val aTokens = a.split(' ').toSet()
            val bTokens = b.split(' ').toSet()
            val overlap = aTokens.count { it in bTokens }.toDouble()
            if (overlap > 0) {
                val dice = (2.0 * overlap) / (aTokens.size + bTokens.size)
                return (0.6 * dice + 0.4 * overlap / aTokens.size).coerceAtMost(0.95)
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

    private val marks = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val separators = Regex("""[^\p{Alnum}']+""")

    internal fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val lower = text.lowercase(Locale.ROOT)
        if (lower.all { it in 'a'..'z' || it in '0'..'9' || it == ' ' || it == '\'' } &&
            !lower.contains("  ")
        ) return lower.trim()
        return Normalizer.normalize(lower, Normalizer.Form.NFD)
            .replace(marks, "")
            .replace(separators, " ")
            .trim()
    }
}
