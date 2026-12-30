package io.github.falcononrails.cue.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** Only these operations are available while looking for an offscreen label. */
internal interface PointHost {
    val settingsPackage: String?
    val searchPackage: String?
    fun capture(): UiSnapshot
    fun openSettingsSearch(): Boolean
    suspend fun enterSearch(query: String, field: UiNode, screen: UiSnapshot): Boolean
    fun scroll(list: UiNode, screen: UiSnapshot, forward: Boolean): Boolean
}

internal sealed interface Location {
    data class Found(val node: UiNode, val screen: UiSnapshot) : Location
    data class CheckImage(val screen: UiSnapshot) : Location
    data class Miss(val message: String) : Location
}

internal class PointLocator(private val host: PointHost) {
    private val changed = Location.Miss("The screen changed while I was looking.")

    suspend fun locate(request: PointRequest, initial: UiSnapshot): Location {
        currentCoroutineContext().ensureActive()
        if (request.visibleOnly || initial.packageName.isBlank() || SafetyGuard.isBlockedPackage(initial.packageName)) {
            return Location.CheckImage(initial)
        }
        val inSearch = initial.packageName == host.searchPackage && AppSearch.control(initial)?.editable == true
        val inSettings = initial.packageName == host.settingsPackage || initial.packageName == host.searchPackage
        if (inSettings || request.inSettings) {
            if (host.searchPackage != null && request.subject.length in 2..80 && request.subject.any(Char::isLetter)) {
                return settingsSearch(request, initial, inSearch)
            }
            if (!inSettings) return Location.Miss("Settings search isn't available on this phone.")
        }
        return lookThroughList(initial) { request.find(it) }
    }

    private fun sameWindow(a: UiSnapshot, b: UiSnapshot) =
        a.packageName == b.packageName && a.windowId == b.windowId

    private suspend fun awaitSearch(initial: UiSnapshot, query: String): UiSnapshot? {
        var previous: UiNode? = null
        var attempts = 0
        while (true) {
            delay(70)
            val screen = host.capture()
            if (screen.packageName == host.searchPackage) {
                val editor = AppSearch.control(screen)?.takeIf { it.editable }
                if (editor != null && editor == previous) {
                    if (editor.text.equals(query, true) || host.enterSearch(query, editor, screen)) return screen
                    if (++attempts >= 3) return null
                }
                previous = editor
            } else if (screen.packageName.isNotBlank() && !sameWindow(initial, screen)) {
                return null
            }
        }
    }

    private suspend fun settingsSearch(request: PointRequest, initial: UiSnapshot, inSearch: Boolean): Location {
        val missing = Location.Miss("I couldn't find ${request.subject} in Settings.")
        if (!sameWindow(initial, host.capture())) return changed
        if (!inSearch && !host.openSettingsSearch()) return Location.CheckImage(initial)
        var query = request.subject
        // Search-as-you-type only. Never submit the editor or click a result.
        val ready = withTimeoutOrNull(4500L) { awaitSearch(initial, query) } ?: return missing
        // Some Android indexes return no results for a complete phrase. Retry one
        // distinctive word, still requiring the original label in the results.
        val keyword = query.split(' ').filter { it.length >= 3 }.maxByOrNull { it.length }
        var previous: UiNode? = null
        val originalField = AppSearch.control(ready) ?: return missing
        var oldText: String? = originalField.text
        var polls = 0
        var populated = 0
        var lastContent = if (query.equals(oldText, true)) emptyList() else ready.resultLabels(originalField)
        repeat(80) { attempt ->
            delay(if (attempt < 12 || previous != null) 75L else 160L)
            val screen = host.capture()
            if (!sameWindow(ready, screen)) return changed
            val editor = AppSearch.control(screen) ?: return changed
            if (!editor.editable) return changed
            if (!editor.text.equals(query, true)) {
                // ACTION_SET_TEXT can succeed before Android refreshes the accessibility cache.
                if (editor.text == oldText && ++polls <= 8) return@repeat
                return changed
            }
            oldText = null
            // The input can update before the previous results have been replaced.
            val content = screen.resultLabels(editor)
            val updated = content.isNotEmpty() && content != lastContent
            val match = if (updated) request.find(screen, resultsOnly = true) else null
            if (match != null && match == previous) return Location.Found(match, screen)
            // A cold Settings index can leave only the toolbar on screen for several seconds.
            populated = if (updated) populated + 1 else 0
            if (match == null && (populated >= 9 || attempt == 60)) {
                if (keyword == null || keyword == query) return missing
                if (!host.enterSearch(keyword, editor, screen)) return missing
                oldText = query
                lastContent = content
                polls = 0
                populated = 0
                query = keyword
            }
            previous = match
        }
        return missing
    }

    private fun UiSnapshot.resultLabels(editor: UiNode): List<String> =
        nodes.filter { !it.editable && !it.scrollable && it.boundsTop >= editor.boundsBottom }
            .map { it.searchableText() }.filter(String::isNotBlank)

    suspend fun lookThroughList(initial: UiSnapshot, find: (UiSnapshot) -> UiNode?): Location {
        currentCoroutineContext().ensureActive()
        val list = initial.verticalList() ?: return Location.CheckImage(initial)
        find(initial)?.let { return Location.Found(it, initial) }
        var screen = initial
        var moved = 0
        suspend fun step(forward: Boolean): Boolean {
            currentCoroutineContext().ensureActive()
            val current = screen.verticalList() ?: return false
            if (current.path != list.path || current.viewId != list.viewId || current.className != list.className) return false
            if (!host.scroll(current, screen, forward)) return false
            delay(320)
            val before = screen
            screen = host.capture()
            return sameWindow(initial, screen) && before.nodes != screen.nodes
        }
        while (moved < 3 && step(true)) {
            moved++
            find(screen)?.let { return Location.Found(it, screen) }
        }
        // Best effort to restore the starting page on a miss.
        while (moved > 0 && sameWindow(initial, screen) && step(false)) moved--
        val fresh = host.capture()
        return if (sameWindow(initial, fresh)) Location.CheckImage(fresh) else changed
    }
}

/** Scroll an exposed list. Never swipe blindly or switch pages in a pager. */
internal fun UiSnapshot.verticalList(): UiNode? {
    if (packageName.isBlank() || SafetyGuard.isBlockedPackage(packageName)) return null
    return nodes.filter {
        it.scrollable && it.enabled && !it.horizontalScroll && !it.editable &&
            it.packageName == packageName && it.width() >= screenWidth / 2 &&
            it.height() >= screenHeight / 3 && !it.className.contains("Pager")
    }.maxByOrNull { it.width() * it.height() }
}
