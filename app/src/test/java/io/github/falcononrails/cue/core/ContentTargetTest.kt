package io.github.falcononrails.cue.core

import kotlinx.coroutines.test.runTest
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

    @Test fun showingContentFollowsANewMatchingPreviewOnly() = runTest {
        val overview = screen.copy(nodes = listOf(tab.copy(selected = false, clickable = true),
            photos.copy(selected = true, clickable = false)))
        for (page in listOf(screen, screen.copy(windowId = 99), screen.copy(packageName = "other"),
            screen.copy(nodes = listOf(add, first.copy(contentDescription = "Other image"))))) {
            val speech = "Show me the menu"
            val task = SpokenTask.parse(speech, { overview }, { emptyList() }) as SpokenTask.Reveal
            val actions = mutableListOf<Int>()
            val runner = ScreenTasks({ page }) { action, _ -> actions.add((action as AgentAction.TapNode).nodeId) }
            runner.run(task, speech, overview)
            assertEquals(if (page == screen) listOf(1, 5) else listOf(1), actions)
        }
    }

    @Test fun namedSectionsAndOrdinalPhotosAreContent() {
        for (text in listOf("Show me the second menu picture", "Let me see the second menu image")) {
            assertEquals(AgentAction.TapNode(6, second.displayLabel()), FastPathRouter.route(text, screen))
        }
        val details = UiNode(7, text = "Ingredients", clickable = true, expandable = true)
        val comments = UiNode(8, text = "View all comments", clickable = true)
        val page = screen.copy(nodes = listOf(details, comments))
        assertEquals(AgentAction.TapNode(7, "Ingredients"), FastPathRouter.route("Show me the ingredients", page))
        assertEquals(AgentAction.TapNode(8, "View all comments"), FastPathRouter.route("Show me comments", page))
        assertEquals(AgentAction.HighlightNode(7, "Ingredients"), FastPathRouter.route("Where are the ingredients?", page))
        assertEquals(AgentAction.HighlightNode(7, "Ingredients"), FastPathRouter.route("Show me the Ingredients button", page))
    }

    @Test fun visionCanSuggestOnlyAnExposedContentDestination() {
        val ids = ContentTarget.choices("menu", screen)
        assertTrue(5 in ids)
        assertFalse(4 in ids)
        fun parse(json: String, allowed: Set<Int> = ids) = ActionParser.forGoal(json, false, true, allowed)
        assertEquals(AgentAction.TapNode(5), parse("""{"tap":5}"""))
        assertTrue(parse("""{"tap":4}""") is AgentAction.HighlightNode)
        assertTrue(parse("""{"tap":5}""", emptySet()) is AgentAction.HighlightNode)
        assertTrue(parse("""{"action":"tap_xy","x":100,"y":500}""") is AgentAction.HighlightCoordinate)
        assertTrue(parse("""{"action":"launch_app","app":"Music"}""") is AgentAction.Answer)
        assertTrue(ContentTarget.choices("menu", screen.copy(packageName = "demo.launcher")).isEmpty())
    }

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
