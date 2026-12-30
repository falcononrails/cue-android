package io.github.falcononrails.cue.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ListQuestionTest {
    private val list = UiNode(1, packageName = "demo", scrollable = true, boundsRight = 1080,
        boundsBottom = 1900, path = listOf(0, 3))
    private fun row(index: Int, name: String, data: String): List<UiNode> {
        val label = UiNode(index * 2, text = name, packageName = "demo", clickable = true,
            path = list.path + listOf(index, 0), clickDepth = 3)
        return listOf(label, label.copy(id = label.id + 1, text = data, path = list.path + listOf(index, 1)))
    }
    private val page = UiSnapshot("demo", 1080, 2400, listOf(list) +
        row(1, "New York", "Sunny, 15°") + row(2, "Tokyo", "Cloudy, 5°") + row(3, "Paris", "7°"))
    private val goal = "What's the weather like in Tokyo?"

    @Test fun resolvesNamedQuestionsFromOneCard() {
        assertTrue(ListQuestion.eligible(goal, page))
        assertEquals("Tokyo", ListQuestion.namedSubject(goal))
        assertEquals("New York", ListQuestion.namedSubject("When is the train for New York?"))
        assertEquals("Montréal", ListQuestion.namedSubject("Quel temps fait-il à Montréal ?"))
        val found = checkNotNull(ListQuestion.find("tokyo", page))
        assertEquals("Tokyo | Cloudy, 5°", ListQuestion.evidence(Location.Found(found, page)))
        assertNull(ListQuestion.find("York", page))
        assertNull(ListQuestion.find("Tokya", page))
        assertNull(ListQuestion.find("Paris", page.copy(nodes = page.nodes + row(4, "Paris", "6°"))))
    }

    @Test fun listClassifierMustReturnANameFromTheQuestion() {
        assertTrue(FastPathRouter.isVisualQuestionCommand("How warm is Tokyo right now"))
        assertTrue(FastPathRouter.isVisualQuestionCommand("Is it raining in tokyo"))
        assertEquals("tokyo", ListQuestion.suggestedSubject("""{"search":"Tokyo"}""", "Is it raining in tokyo?"))
        assertEquals("Tokyo", ListQuestion.suggestedSubject("""{"search":"Tokyo"}""", "How warm is Tokyo right now?"))
        assertNull(ListQuestion.suggestedSubject("""{"search":"train"}""", "What time does the train leave?"))
        assertNull(ListQuestion.suggestedSubject("""{"search":"Kyoto"}""", goal))
        assertNull(ListQuestion.suggestedSubject("""{"search":"How many are there"}""", "How many are there?"))
        assertNull(ListQuestion.suggestedSubject("""{"tap":42}""", goal))
    }

    @Test fun noScrollingForScopedQuestionsAndUnrelatedControls() {
        for (text in listOf("What's on this screen?", "What is visible here?", "What's in Tokyo without scrolling?")) {
            assertFalse(text, ListQuestion.eligible(text, page))
        }
        assertFalse(ListQuestion.eligible(goal, page.copy(packageName = "com.venmo")))
        assertFalse(ListQuestion.eligible(goal, page.copy(nodes = listOf(list.copy(horizontalScroll = true)) + page.nodes.drop(1))))
        assertFalse(ListQuestion.eligible(goal, page.copy(nodes = listOf(list.copy(path = listOf(1))) + page.nodes.drop(1))))
        assertFalse(ListQuestion.eligible(goal, page.copy(nodes = listOf(list) + row(1, "Tokyo", "5°"))))
    }

    @Test fun canSuggestAnExposedAddControlOnlyWhenUnambiguous() {
        val add = UiNode(20, contentDescription = "Add a station", clickable = true,
            className = "android.widget.FloatingActionButton", packageName = "demo")
        fun suggestion(vararg nodes: UiNode) = ListQuestion.addControl(page.copy(nodes = page.nodes + nodes))
        assertEquals(add, suggestion(add))
        assertNull(suggestion(add, add.copy(id = 21, contentDescription = "Add a trip")))
        assertNull(suggestion(add.copy(contentDescription = "Add a payment card", enabled = false)))
        assertNull(suggestion(add.copy(packageName = "other")))
    }

    @Test fun findsAnOffscreenEntryWithoutTappingOrTyping() = runTest {
        val host = object : PointHost {
            override val settingsPackage: String? = null
            override val searchPackage: String? = null
            var moves = 0
            override fun capture() = page
            override fun openSettingsSearch(): Boolean = error("Unexpected navigation")
            override suspend fun enterSearch(query: String, field: UiNode, screen: UiSnapshot): Boolean = error("Unexpected text")
            override fun scroll(list: UiNode, screen: UiSnapshot, forward: Boolean): Boolean {
                assertTrue(forward)
                moves++
                return true
            }
        }
        val initial = page.copy(nodes = listOf(list) + row(1, "Kyoto", "9°") + row(2, "Oslo", "3°"))
        val locator = PointLocator(host)
        val found = locator.lookThroughList(initial) { ListQuestion.find("Tokyo", it) } as Location.Found
        assertEquals("Tokyo", found.node.text)
        assertEquals(1, host.moves)
        assertTrue(locator.lookThroughList(page) { ListQuestion.find("New York", it) } is Location.Found)
        assertEquals(1, host.moves)
    }
}
