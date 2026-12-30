package io.github.falcononrails.cue.core

import org.junit.Assert.*
import org.junit.Test

class ContentTargetTest {
    private val tab = UiNode(1, text = "Menu", clickable = false, selected = true, boundsLeft = 300,
        boundsTop = 388, boundsRight = 405, boundsBottom = 443)
    private val photos = tab.copy(id = 2, text = "Photos", clickable = true, selected = false,
        boundsLeft = 714, boundsRight = 835)
    private val header = UiNode(3, text = "Menu", boundsTop = 645, boundsRight = 175, boundsBottom = 713)
    private val add = UiNode(4, text = "Add menu", clickable = true, boundsLeft = 824,
        boundsTop = 616, boundsRight = 1080, boundsBottom = 742)
    private val first = UiNode(5, contentDescription = "Menu photo number 1", clickable = true,
        className = "android.widget.ImageView", boundsLeft = 42, boundsTop = 753, boundsRight = 336, boundsBottom = 1047)
    private val second = first.copy(id = 6, contentDescription = "Menu photo number 2", boundsLeft = 357, boundsRight = 651)
    private val screen = UiSnapshot("any.app", 1080, 2410, listOf(tab, photos, header, add, second, first))

    @Test fun selectedTabHasDistinctContentHeadingAndAddButton() {
        for (command in listOf("Show me the menu.", "Open menu", "Click the first menu picture",
            "No close. I meant click on the first menu picture.")) {
            assertEquals(command, AgentAction.TapNode(5, first.displayLabel()), FastPathRouter.route(command, screen))
        }
        assertEquals(AgentAction.TapNode(6, second.displayLabel()), FastPathRouter.route("open the second menu image", screen))
        for (command in listOf("Where's the menu?", "Show me the menu tab", "Circle menu", "Show me menu on screen")) {
            assertEquals(command, AgentAction.HighlightNode(1, "Menu"), FastPathRouter.route(command, screen))
        }
    }

    @Test fun selectedPeerIdentifiesAnInactiveDestination() {
        assertEquals(AgentAction.TapNode(2, "Photos"), FastPathRouter.route("Show me the photos", screen))
        assertEquals(AgentAction.HighlightNode(2, "Photos"), FastPathRouter.route("Show me where Photos is", screen))
        val other = screen.copy(nodes = listOf(photos.copy(text = "Forecast"), tab.copy(text = "Today")))
        assertEquals(AgentAction.TapNode(2, "Forecast"), FastPathRouter.route("Show me the forecast", other))
        val tabRole = UiNode(8, contentDescription = "Forecast, Tab, 2 of 5", clickable = true)
        assertEquals(8, (FastPathRouter.route("Show me the forecast", other.copy(nodes = listOf(tabRole))) as AgentAction.TapNode).nodeId)
    }

    @Test fun ambiguousOrUnsafeLabelsCannotAuthorizeActivation() {
        for (option in listOf(photos.copy(checkable = true), photos.copy(enabled = false), photos.copy(text = "Pay"),
            photos.copy(text = "Cancel"), photos.copy(text = "Delete"), photos.copy(text = "Add menu"))) {
            assertTrue(FastPathRouter.route("Show me " + option.text, screen.copy(nodes = listOf(tab, option))) is AgentAction.HighlightNode)
        }
        assertTrue(FastPathRouter.route("Show me the menu", screen.copy(nodes = listOf(tab, header, add))) is AgentAction.HighlightNode)
        val onlyAdd = screen.copy(nodes = listOf(add))
        for (command in listOf("Show me the menu", "menu", "Open menu", "Tap menu")) {
            assertTrue(command, FastPathRouter.route(command, onlyAdd) is AgentAction.Answer)
        }
        assertEquals(AgentAction.TapNode(4, "Add menu"), FastPathRouter.route("Tap Add menu", onlyAdd))
        assertFalse(FastPathRouter.route("Show me the photos", screen.copy(packageName = "demo.launcher")) is AgentAction.TapNode)
    }
}
