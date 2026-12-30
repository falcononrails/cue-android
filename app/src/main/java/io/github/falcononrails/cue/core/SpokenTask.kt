package io.github.falcononrails.cue.core

/** Keep app names and typed values tied to what was spoken. Never fuzzy-match a destination app. */
internal sealed class SpokenTask(val app: AppEntry?) {
    enum class Key { NEXT, PREVIOUS, PAUSE, RESUME }
    class Transport(val key: Key) : SpokenTask(null)
    class Play(app: AppEntry?, val query: String) : SpokenTask(app)
    class Search(app: AppEntry?, val query: String) : SpokenTask(app)
    class Reveal(app: AppEntry?, val subject: String) : SpokenTask(app)
    class Accounts(app: AppEntry?, val index: Int?) : SpokenTask(app)
    class BrowsePhotos(val open: AgentAction.TapNode?, val direction: ScrollDirection) : SpokenTask(null)
    class Trip(app: AppEntry?, val destination: String?) : SpokenTask(app)
    class Clarify(val message: String) : SpokenTask(null)

    companion object {
        private fun pattern(s: String) = Regex(s, RegexOption.IGNORE_CASE)
        private val openThen = pattern("""^(?:open|launch|go to) (.+?)(?:,? (?:and |then |and then )|, )(?=(?:search|look up|find|book|plan|switch|show|play) )""")
        private val trailingApp = pattern(""" (?:in|on|using|with|via|through) """)
        private val search = pattern("""^(?:search(?: for)?|look up|look for|find(?: me)?|cherche|recherche) (.+)$""")
        private val play = pattern("""^(?:play|put on|listen to) (.+)$""")
        private val anySong = setOf("a song", "some music", "music", "a track", "something", "any song")
        private val transport = pattern("""^(?:play |go to |skip to )?(?:the )?(next|previous|last|pause|resume|skip|play)(?: (?:the |my )?(?:song|music|track|one|playback|video|it))?$""")

        private val appFirst = pattern("""^search (?:(?:on|in) )?(.+?) for (.+)$""")
        private val accountWords = pattern("""\b(?:accounts?|profiles?|e-?mails?)\b""")
        private val switch = pattern("""^(?:switch|change|swap|use|select|choose|go to|log into)\b""")
        private val list = pattern("""^(?:show|list|open|see|display|what are|which|can i see|i have)\b""")
        private val followUp = pattern("""^(?:(?:open|pick|choose|select|tap|click|use|switch to|go to) )?(?:the )?(?:number )?(\w+)(?: one| account| profile)?$""")
        private val ride = pattern("""^(?:book|request|plan|get|order|call|reserve|schedule|i need|i want)(?: me)? (?:an? |my )?(ride|cab|taxi|trip|car)(?: to (.+))?$""")
        private val hire = pattern("""^(?:book|request|plan|get|order|call|reserve)(?: me)? (?:an? )?(.+?)(?: ride)?(?: to (.+))?$""")
        private val to = pattern("""^(?:take me to|go to|to|destination is) (.+)$""")
        private val filler = pattern("""^(?:the |my )| (?:app|application)$""")
        private val politeEnd = pattern(""",? please$""")
        private val position = pattern("""\b(?:number |account |profile )?([1-9]\d?)\b""")

        private fun index(text: String): Int? =
            text.split(' ').firstNotNullOfOrNull { FastPathRouter.ordinalMap[it] }
                ?: position.find(text)?.groupValues?.get(1)?.toInt()?.minus(1)

        private fun exact(value: String, apps: List<AppEntry>): AppEntry? {
            val name = filler.replace(FastPathRouter.normalize(value), "")
            if (name.isBlank()) return null
            return FastPathRouter.exactApp(name, apps)
        }

        fun parse(
            raw: String,
            screen: () -> UiSnapshot,
            installed: () -> List<AppEntry>,
            inChooser: (UiSnapshot) -> Boolean = { false },
        ): SpokenTask? {
            val apps by lazy(LazyThreadSafetyMode.NONE, installed)
            val initial by lazy(LazyThreadSafetyMode.NONE, screen)
            var text = politeEnd.replace(FastPathRouter.stripPolitePrefix(raw.trim().trimEnd('.', '?', '!')).trim(), "")
            val first = openThen.find(text)
            var app = first?.let { exact(it.groupValues[1], apps) ?: return Clarify("Which app should I open?") }
            if (first != null) text = text.drop(first.value.length)

            val norm = FastPathRouter.normalize(text)
            if (norm.startsWith("type ") || norm.startsWith("write ")) return null
            if (app == null) Gallery.parse(norm) { initial }?.let { return it }
            if (followUp.matches(norm) && index(norm) != null && (AccountPicker.visible(initial) || inChooser(initial))) {
                return Accounts(null, index(norm))
            }
            to.matchEntire(text)?.let {
                if (TravelField.find(initial)?.editable == true) return Trip(null, it.groupValues[1])
            }
            if (norm != "previous" && norm != "play store" && norm != "play music") {
                transport.matchEntire(norm)?.let {
                    return Transport(when (it.groupValues[1]) {
                        "next", "skip" -> Key.NEXT
                        "previous", "last" -> Key.PREVIOUS
                        "pause" -> Key.PAUSE
                        else -> Key.RESUME
                    })
                }
            }
            val change = switch.containsMatchIn(norm)
            val account = (change || list.containsMatchIn(norm)) && accountWords.containsMatchIn(norm) &&
                (Regex("""\b(accounts?|profiles?)\b""").containsMatchIn(norm) ||
                    change && (index(norm) != null || "other" in norm || "switch" in norm))
            if (account || change && index(norm) != null) {
                val words = " $norm "
                val named = apps.filter { candidate ->
                    candidate.normalizedNames.any {
                        it.length >= 3 && it !in setOf("email", "mail", "profile", "account") && " $it " in words
                    }
                }
                app = app ?: named.singleOrNull()
                if (account || app != null) {
                    if (app == null && named.isNotEmpty()) return Clarify("Which app has the account?")
                    return Accounts(app, if (change) index(norm) else null)
                }
            }

            appFirst.matchEntire(text)?.let {
                val target = exact(it.groupValues[1], apps)
                if (target != null && app == null) return Search(target, it.groupValues[2])
            }
            if (app == null && (search.matches(text) || play.matches(text) || hire.matches(text) || text.startsWith("show me ", true))) {
                if (FastPathRouter.pointRequest(text)?.inSettings == true) return null
                val suffix = trailingApp.findAll(text).lastOrNull()
                if (suffix != null) {
                    val target = exact(text.substring(suffix.range.last + 1), apps)
                    if (target != null) {
                        app = target
                        text = text.take(suffix.range.first)
                    }
                }
            }
            if (norm != "play store") play.matchEntire(text)?.let {
                val query = it.groupValues[1].trim()
                if (app == null && trailingApp.containsMatchIn(query)) return Clarify("Which music app should I use?")
                return Play(app, if (FastPathRouter.normalize(query) in anySong) "" else query)
            }
            ride.matchEntire(text)?.let {
                return Trip(app, it.groupValues[2].ifBlank { null })
            }
            hire.matchEntire(text)?.let {
                val target = exact(it.groupValues[1], apps)
                if (target != null) return Trip(target, it.groupValues[2].ifBlank { null })
            }
            search.matchEntire(text)?.let {
                if (app == null && (norm.startsWith("find the cheapest") || norm.startsWith("find the best"))) return null
                val query = it.groupValues[1]
                if (app == null && (norm.startsWith("find ") || norm.startsWith("look for ")) &&
                    AppSearch.control(initial) == null) return null
                return Search(app, query)
            }
            val point = FastPathRouter.pointRequest(text)
            if (point?.showContent == true && (app != null || ContentTarget.resolve(point.subject, initial) != null)) {
                return Reveal(app, point.subject)
            }
            return null
        }
    }
}
