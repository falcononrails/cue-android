package io.github.falcononrails.cue.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A short, cancellable sequence. A failed step ends the task without handing it to a tap planner. */
internal class ScreenTasks(
    private val capture: () -> UiSnapshot,
    private val dialog: AccountDialog = AccountDialog(),
    private val readPicker: suspend (UiSnapshot) -> List<Int> = { emptyList() },
    private val playing: () -> Boolean = { false },
    private val request: (AppEntry?, String, Boolean) -> Boolean = { _, _, _ -> false },
    private val dispatch: suspend (AgentAction, UiSnapshot) -> Boolean,
) {
    class AccountDialog {
        private var pkg = ""
        private var window = -1
        private var until = 0L
        fun remember(screen: UiSnapshot) {
            pkg = screen.packageName
            window = screen.windowId
            until = System.nanoTime() + 45_000_000_000L
        }

        fun matches(screen: UiSnapshot) = System.nanoTime() < until &&
            screen.packageName == pkg && screen.windowId == window && screen.nodes.isEmpty()

        fun clear() { until = 0L }
    }

    private suspend fun await(
        pkg: String,
        from: String = pkg,
        ready: (UiSnapshot) -> Boolean,
    ): UiSnapshot? = withTimeoutOrNull(3500L) {
        var arrived = from == pkg
        var match: UiSnapshot? = null
        while (match == null) {
            delay(75)
            val snapshot = capture()
            when (snapshot.packageName) {
                "" -> continue
                pkg -> {
                    arrived = true
                    if (ready(snapshot)) match = snapshot
                }
                else -> if (arrived || snapshot.packageName != from) return@withTimeoutOrNull null
            }
        }
        match
    }

    private suspend fun act(action: AgentAction, screen: UiSnapshot, speech: String): Boolean {
        currentCoroutineContext().ensureActive()
        if (SafetyGuard.evaluate(action, screen, speech).verdict != SafetyVerdict.ALLOW) return false
        return dispatch(action, screen)
    }

    suspend fun run(task: SpokenTask, speech: String, initial: UiSnapshot): String {
        if (task is SpokenTask.Clarify) return task.message
        val app = task.app
        val pkg = app?.packageName ?: initial.packageName
        if (SafetyGuard.isBlockedPackage(pkg)) return "Cue won't interact with a banking or payment app."
        if (pkg.isBlank()) return "I can't see the current app."
        if (task is SpokenTask.BrowsePhotos) {
            val viewer = if (task.open == null) initial else {
                if (!act(task.open, initial, speech)) return "I couldn't open that photo."
                await(pkg) { Gallery.pager(it) != null } ?: return "I couldn't find a photo viewer to scroll."
            }
            if (Gallery.pager(viewer) == null || !act(AgentAction.Scroll(task.direction), viewer, speech)) {
                return "I couldn't scroll that photo viewer."
            }
            return if (task.direction == ScrollDirection.RIGHT) "Scrolled right" else "Scrolled left"
        }
        if (task is SpokenTask.Play || task is SpokenTask.Search) {
            if (app != null && SafetyGuard.evaluate(AgentAction.LaunchApp(app.label, pkg), initial, speech)
                    .verdict != SafetyVerdict.ALLOW) return "I couldn't open that app."
            if (SafetyGuard.matchesPaymentIntent(speech) || SafetyGuard.matchesConfirmIntent(speech, "")) {
                return "Please enter that yourself."
            }
            currentCoroutineContext().ensureActive()
            if (task is SpokenTask.Play) {
                return play(task, speech)
            }
            if (task is SpokenTask.Search && app != null && request(app, task.query, false)) {
                // Some apps advertise ACTION_SEARCH but just open their home tab.
                val query = FastPathRouter.normalize(task.query)
                val result = withTimeoutOrNull(1500L) {
                    await(pkg, initial.packageName) { s ->
                        query.isNotBlank() && s.nodes.any {
                            FastPathRouter.normalize(it.searchableText()).contains(query)
                        }
                    }
                }
                if (result != null) return "Searched for " + task.query
                val current = capture()
                if (current.packageName != pkg) return "I couldn't verify the search."
                return run(SpokenTask.Search(null, task.query), speech, current)
            }
        }
        val launch = app != null && initial.packageName != pkg
        if (app != null && launch && !act(AgentAction.LaunchApp(app.label, pkg), initial, speech)) {
            return "I couldn't open " + app.label + "."
        }
        if (task is SpokenTask.Reveal) {
            val subject = task.subject
            val start = if (!launch) initial else await(pkg, initial.packageName) {
                ContentTarget.resolve(subject, it) != null || AppSearch.control(it) != null
            } ?: return "I couldn't find $subject."
            val target = ContentTarget.resolve(subject, start)
            if (target == null) {
                if (app != null && AppSearch.control(start) != null) {
                    return run(SpokenTask.Search(null, subject), speech, start)
                }
                return "I couldn't find $subject."
            }
            if (!act(target, start, speech)) return "I couldn't open $subject."
            // A tab can reveal a strip of previews. Only follow a newly visible, matching photo.
            if (ContentTarget.preview(subject, start) == null) {
                val page = withTimeoutOrNull(1100L) {
                    await(pkg) { it.windowId == start.windowId && ContentTarget.preview(subject, it) != null }
                }
                if (page != null) {
                    val preview = ContentTarget.preview(subject, page)
                    if (preview != null && act(preview, page, speech)) return "Opened " + preview.label
                }
            }
            return "Opened $subject"
        }
        fun ready(s: UiSnapshot) = when (task) {
            is SpokenTask.Accounts -> dialog.matches(s) || AccountPicker.visible(s) || AccountPicker.opener(s) != null
            is SpokenTask.Trip -> TravelField.find(s) != null
            is SpokenTask.Search -> AppSearch.control(s) != null
            else -> false
        }
        val screen = if (!launch && ready(initial)) initial else await(pkg, initial.packageName, ::ready)
        val stable = if (screen != null && launch) {
            delay(150)
            val fresh = capture()
            when {
                fresh.packageName != pkg -> null
                ready(fresh) -> fresh
                else -> await(pkg, ready = ::ready)
            }
        } else screen
        return when (task) {
            is SpokenTask.Accounts -> accounts(task, stable ?: return "I couldn't find the account picker here.", speech)
            is SpokenTask.Trip -> trip(task, stable ?: return "Open the ride app's destination field first.", speech)
            is SpokenTask.Search -> {
                if (stable == null) return "I couldn't find a search box here."
                if (AppSearch.run(task.query, speech, stable, capture, dispatch)) "Searched for " + task.query
                else "I couldn't finish the search. Check the search box."
            }
            else -> error("Unhandled task")
        }
    }

    private suspend fun play(task: SpokenTask.Play, speech: String): String {
        val app = task.app
        val wasPlaying = playing()
        val sent = request(app, task.query, true)
        if (sent) {
            if (wasPlaying || app == null) return "Playback requested"
            repeat(12) {
                delay(120)
                if (playing()) return "Playing"
            }
        }
        if (app == null) return "Which music app should I use?"
        val pkg = app.packageName
        val current = capture()
        if (sent && current.packageName != pkg) return "Check the player."
        if (!sent && task.query.isBlank() && current.packageName != pkg) {
            if (!act(AgentAction.LaunchApp(app.label, pkg), current, speech)) return "I couldn't open the player."
        }
        val wanted = FastPathRouter.normalize(task.query)
        fun control(s: UiSnapshot): UiNode? = s.nodes.singleOrNull { node ->
            node.packageName == pkg && node.clickable && node.enabled && !node.editable &&
                listOf(node.contentDescription, node.text).any {
                    val label = FastPathRouter.normalize(it)
                    if (wanted.isBlank()) label == "play" || label == "resume playback"
                    else label == "play $wanted" || label == "play song $wanted"
                }
        }
        if (wanted.isNotBlank() && (current.packageName != pkg || control(current) == null)) {
            val result = run(SpokenTask.Search(app, task.query), speech, current)
            if (!result.startsWith("Searched for")) return result
        }
        val choose = "Choose a result in " + app.label + "."
        val ready = await(pkg, current.packageName) { control(it) != null } ?: return choose
        val play = control(ready) ?: return choose
        if (!wasPlaying && playing()) return "Playing"
        if (!act(AgentAction.TapNode(play.id), ready, speech)) return choose
        repeat(15) {
            delay(140)
            if (playing()) return "Playing"
        }
        return "Check the player."
    }

    private suspend fun accounts(task: SpokenTask.Accounts, start: UiSnapshot, speech: String): String {
        var screen = start
        val pkg = start.packageName
        val missing = "I couldn't find the other accounts."
        if (!dialog.matches(screen) && !AccountPicker.visible(screen)) {
            val control = AccountPicker.opener(screen) ?: return missing
            if (!act(AgentAction.TapNode(control.id), screen, speech)) return missing
            val id = AccountPicker.identity(control)
            screen = await(pkg) { AccountPicker.visible(it) ||
                id != null && it.windowId != start.windowId && it.nodes.isEmpty() } ?: return missing
            if (id != null && screen.nodes.isEmpty()) {
                delay(340)
                screen = capture()
                if (screen.packageName != pkg || screen.windowId == start.windowId) return missing
                if (screen.nodes.isEmpty()) dialog.remember(screen)
            }
        }
        AccountPicker.expand(screen)?.let { expand ->
            if (!act(AgentAction.TapNode(expand.id), screen, speech)) return missing
            screen = await(pkg) { AccountPicker.choices(it).isNotEmpty() } ?: return missing
        }
        val index = task.index ?: return "Choose an account below the current one."
        if (dialog.matches(screen)) return pointToAccount(screen, index, speech)
        val choices = AccountPicker.choices(screen)
        val choice = choices.getOrNull(index) ?: return "I see " + choices.size + " other accounts here."
        val id = AccountPicker.identity(choice) ?: return missing
        // Expansion can reorder rows. Require a second read of the same identity at the requested position.
        delay(120)
        val fresh = capture()
        if (fresh.packageName != pkg || fresh.windowId != screen.windowId) return missing
        val target = AccountPicker.choices(fresh).getOrNull(index) ?: return missing
        if (AccountPicker.identity(target) != id || !act(AgentAction.TapNode(target.id), fresh, speech)) {
            return "The account list changed. Please choose again."
        }
        return verifyAccount(pkg, id, index)
    }

    // A visible chooser can withhold its controls from accessibility. In that case
    // use only a pointer. A recognized line of text is never a tap target.
    private suspend fun pointToAccount(screen: UiSnapshot, index: Int, speech: String): String {
        val missing = "I can't verify the order here. Tap the account you want."
        val y = readPicker(screen).getOrNull(index) ?: return missing
        if (!dialog.matches(capture())) return missing
        val point = AgentAction.HighlightCoordinate(320, y * 1000 / screen.screenHeight, "Choose account")
        if (!act(point, screen, speech)) return missing
        return "Tap the highlighted account to switch."
    }

    private suspend fun verifyAccount(pkg: String, id: String, index: Int): String {
        val verified = await(pkg) {
            !AccountPicker.visible(it) && AccountPicker.opener(it)?.let(AccountPicker::identity) == id
        }
        return if (verified == null) "I couldn't verify the switch." else "Switched to account " + (index + 1) + "."
    }

    private suspend fun trip(task: SpokenTask.Trip, start: UiSnapshot, speech: String): String {
        val missing = "I couldn't open the destination field."
        var screen = start
        var field = TravelField.find(screen) ?: return missing
        if (!field.editable) {
            if (!act(AgentAction.TapNode(field.id), screen, speech)) return missing
            screen = await(start.packageName) { TravelField.find(it)?.editable == true } ?: return missing
            field = TravelField.find(screen) ?: return missing
        }
        val destination = task.destination ?: return "Where to?"
        if (!act(AgentAction.TypeText(destination, field.id, submit = false), screen, speech)) return missing
        val entered = await(start.packageName) {
            it.windowId == screen.windowId && it.nodes.any { node ->
                node.editable && node.path == field.path && node.text.equals(destination, true)
            }
        }
        return if (entered == null) "Check the destination." else "Choose the destination and review the ride."
    }
}
