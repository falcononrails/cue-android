package io.github.falcononrails.cue.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PointLocatorTest {
    private val request = PointRequest("Sleep timer setting", inSettings = false, visibleOnly = false)
    private val settings = UiSnapshot("vendor.preferences", 1080, 2400, listOf(), windowId = 1)
    private val field = UiNode(1, packageName = "vendor.index", hintText = "Search settings", editable = true, clickable = true)
    private val result = UiNode(2, packageName = "vendor.index", text = "Sleep timer", clickable = true)
    private val search = settings.copy(packageName = "vendor.index", nodes = listOf(field), windowId = 2)
    private val list = UiNode(3, packageName = "library", scrollable = true, boundsRight = 1080, boundsBottom = 1400)
    private val library = settings.copy(packageName = "library", nodes = listOf(list))

    private inner class Host(var current: UiSnapshot) : PointHost {
        override val settingsPackage = settings.packageName
        override val searchPackage = search.packageName
        var opened = 0
        var typed: String? = null
        var afterOpen = search
        var rows = listOf(result)
        var singleWordIndex = false
        var indexDelay = 0
        var previousEditorReads = 0
        var leaveList = false
        var page = 0
        var showAt = 2
        val moves = mutableListOf<Boolean>()

        override fun capture(): UiSnapshot {
            if (typed != null && previousEditorReads-- > 0) return search
            if (typed != null && indexDelay-- > 0) return current.copy(nodes = current.nodes.take(1))
            return current
        }
        override fun openSettingsSearch(): Boolean {
            opened++
            current = afterOpen
            return true
        }
        override suspend fun enterSearch(query: String, field: UiNode, screen: UiSnapshot): Boolean {
            typed = query
            val matches = if (singleWordIndex && ' ' in query) listOf(UiNode(9, text = "No results")) else rows
            current = screen.copy(nodes = listOf(field.copy(text = query)) + matches)
            return true
        }
        override fun scroll(list: UiNode, screen: UiSnapshot, forward: Boolean): Boolean {
            moves += forward
            page += if (forward) 1 else -1
            val label = if (page == showAt) "Sleep timer" else "Row $page"
            current = if (leaveList) search else library.copy(nodes = listOf(list, UiNode(4, text = label)))
            return true
        }
    }

    @Test fun lookupUsesDeviceSearchAndCirclesTheResult() = runTest {
        val host = Host(settings)
        val found = PointLocator(host).locate(request, settings) as Location.Found
        assertEquals(1, host.opened)
        assertEquals("Sleep timer", host.typed)
        assertEquals(result, found.node)
        assertEquals(2, found.screen.windowId)
    }

    @Test fun searchNeverCirclesAnEchoOrTypesIntoAnUnrelatedWindow() = runTest {
        val host = Host(settings)
        host.rows = emptyList()
        assertTrue(PointLocator(host).locate(request, settings) is Location.Miss)
        val switched = Host(settings)
        switched.afterOpen = search.copy(packageName = "chat")
        assertTrue(PointLocator(switched).locate(request, settings) is Location.Miss)
        assertNull(switched.typed)
        val unrelated = Host(settings)
        unrelated.afterOpen = search.copy(nodes = listOf(field.copy(hintText = "Message")))
        assertTrue(PointLocator(unrelated).locate(request, settings) is Location.Miss)
        assertNull(unrelated.typed)
    }

    @Test fun listStopsAtMatchWithoutOpeningAnything() = runTest {
        val host = Host(library)
        val match = PointLocator(host).locate(request, library) as Location.Found
        assertEquals("Sleep timer", match.node.text)
        assertEquals(listOf(true, true), host.moves)
        assertEquals(0, host.opened)
        assertNull(host.typed)
    }

    @Test fun singleWordIndexStillRequiresTheFullTarget() = runTest {
        val host = Host(settings)
        host.singleWordIndex = true
        val found = PointLocator(host).locate(request, settings) as Location.Found
        assertEquals(result, found.node)
        assertEquals("Sleep", host.typed)
        val unrelated = Host(settings)
        unrelated.singleWordIndex = true
        unrelated.rows = listOf(result.copy(text = "Sleep mode"))
        assertTrue(PointLocator(unrelated).locate(request, settings) is Location.Miss)
    }

    @Test fun listMissIsBoundedAndTriesToRestoreStartingPage() = runTest {
        val host = Host(library)
        host.showAt = 50
        assertTrue(PointLocator(host).locate(request, library) is Location.CheckImage)
        assertEquals(listOf(true, true, true, false, false, false), host.moves)
        assertEquals(0, host.page)
    }

    @Test fun waitsForStaleTextAndEmptyIndexWithoutReplacingTheQuery() = runTest {
        val host = Host(settings)
        host.previousEditorReads = 2
        host.indexDelay = 20
        val match = PointLocator(host).locate(request, settings) as Location.Found
        assertEquals(result, match.node)
        assertEquals("Sleep timer", host.typed)
    }

    @Test fun aWindowChangeStopsScrollingImmediately() = runTest {
        val host = Host(library)
        host.leaveList = true
        assertTrue(PointLocator(host).locate(request, library) is Location.Miss)
        assertEquals(listOf(true), host.moves)
    }

    @Test fun screenOnlyAndProtectedAppsNeverMoveOrType() = runTest {
        val host = Host(settings)
        val locator = PointLocator(host)
        assertTrue(locator.locate(request.copy(visibleOnly = true), settings) is Location.CheckImage)
        assertTrue(locator.locate(request.copy(inSettings = true), settings.copy(packageName = "com.paypal.android.p2pmobile")) is Location.CheckImage)
        assertEquals(0, host.opened)
        assertTrue(host.moves.isEmpty())
        assertNull(host.typed)
    }
}
