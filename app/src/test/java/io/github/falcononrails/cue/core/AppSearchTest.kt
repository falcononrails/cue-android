package io.github.falcononrails.cue.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class AppSearchTest {
    private val button = UiNode(2, contentDescription = "Search along route", clickable = true, packageName = "demo")
    private val box = UiNode(8, hintText = "Search", editable = true, packageName = "demo")
    private val close = button.copy(id = 1, contentDescription = "Exit navigation")
    private val initial = UiSnapshot("demo", 1080, 2400, listOf(close, button))
    private val editor = initial.copy(nodes = listOf(box))
    private val speech = "Nearby restaurants?"

    @Test fun onlyWholeWordsFromTheUtteranceCanBecomeAQuery() {
        assertEquals("restaurants", AppSearch.spokenQuery("""{"search":"Restaurants"}""", speech))
        assertEquals("cafés", AppSearch.spokenQuery("""{"search":"cafés"}""", "Des cafés à proximité ?"))
        assertEquals("coffee shop", AppSearch.spokenQuery("""{"search": "coffee shop"}""", "Closest coffee shop?"))
        for (reply in listOf(
            "READ", """{"search":"restaurant"}""", """{"search":"new words"}""", """{"tap":1}""",
            """{"search":"restaurants","tap":1}""", """{"search":"restaurants"}{"tap":1}""",
            """{"search":"nearby","search":"restaurants"}""", """{"search":" "}""",
        )) assertNull(reply, AppSearch.spokenQuery(reply, speech))
        assertNull(AppSearch.spokenQuery("""{"search":"1234"}""", "What is code 1234?"))
    }

    @Test fun searchDecisionsNeverComeFromScreenAnswers() {
        assertTrue(ActionParser.forGoal("""{"search":"restaurants"}""", true, false) is AgentAction.Answer)
        assertTrue(FastPathRouter.isUnresolvedPhrase("Nearby restaurants"))
        assertFalse(FastPathRouter.isUnresolvedPhrase("Please tap Search"))
        assertFalse(FastPathRouter.isUnresolvedPhrase("Open Maps"))
        assertEquals(AgentAction.TypeText("ramen", box.id, true), FastPathRouter.route("Search for ramen", editor))
    }

    @Test fun opensSearchAndUsesTheFreshEditorInsteadOfClosingTheTask() = runTest {
        val actions = mutableListOf<AgentAction>()
        var frames = 0
        assertTrue(AppSearch.run("restaurants", speech, initial, { if (++frames < 3) initial else editor }) { action, _ ->
            actions.add(action)
        })
        assertEquals(listOf(AgentAction.TapNode(2, "Search along route"), AgentAction.TypeText("restaurants", 8, true)), actions)
    }

    @Test fun handlesAnIntermediateSearchSheetAndAnAlreadyOpenField() = runTest {
        val sheet = initial.copy(nodes = listOf(button.copy(id = 3, contentDescription = "Search")))
        val actions = mutableListOf<AgentAction>()
        assertTrue(AppSearch.run("restaurants", speech, initial, { if (actions.size == 1) sheet else editor }) { action, _ ->
            actions.add(action)
        })
        assertEquals(3, actions.size)
        assertEquals(AgentAction.TapNode(3, "Search"), actions[1])
        assertTrue(AppSearch.run("cafés", "Des cafés ?", editor.copy(nodes = listOf(box.copy(hintText = "Rechercher"))),
            { error("Editor is already open") }) { action, _ -> action == AgentAction.TypeText("cafés", 8, true) })
    }

    @Test fun ignoresUnrelatedDisabledAmbiguousAndPaymentControls() {
        for (candidate in listOf(
            box.copy(hintText = "Message", text = "Search", viewId = "com.search.app:id/message"),
            box.copy(enabled = false), box.copy(packageName = "another"),
            button.copy(contentDescription = "Clear search"),
        )) assertNull(AppSearch.control(initial.copy(nodes = listOf(candidate))))
        assertNull(AppSearch.control(initial.copy(nodes = listOf(box, box.copy(id = 10)))))
        assertNull(AppSearch.control(initial.copy(packageName = "com.paypal.android.p2pmobile",
            nodes = listOf(box.copy(packageName = "com.paypal.android.p2pmobile")))))
    }

    @Test fun acceptsLayoutMotionButRejectsAReplacementTargetOrWindow() {
        assertTrue(AppSearch.sameControl(editor, editor.copy(nodes = listOf(box.copy(boundsTop = 90)))))
        assertFalse(AppSearch.sameControl(editor, editor.copy(windowId = 91)))
        assertFalse(AppSearch.sameControl(editor, editor.copy(nodes = listOf(box.copy(path = listOf(2))))))
        assertFalse(AppSearch.sameControl(editor, editor.copy(nodes = listOf(box.copy(hintText = "Search mail")))))
    }

    @Test fun noRetryOnUnchangedScreenOrSubmissionIntoAnotherAppOrChat() = runTest {
        for (next in listOf(initial, editor.copy(packageName = "other", nodes = listOf(box.copy(packageName = "other"))),
            editor.copy(nodes = listOf(box.copy(hintText = "Message"))))) {
            val actions = mutableListOf<AgentAction>()
            assertFalse(AppSearch.run("restaurants", speech, initial, { next }) { action, _ -> actions.add(action) })
            assertEquals(listOf(AgentAction.TapNode(2, "Search along route")), actions)
        }
    }

    @Test fun safetyAndCancellationAreCheckedBeforeDispatch() = runTest {
        for (goal in listOf("Pay now?", "Delete account?")) {
            assertFalse(AppSearch.run(goal, goal, initial, { editor }) { _, _ -> error("Unsafe dispatch") })
        }
        val actions = mutableListOf<AgentAction>()
        val job = launch { AppSearch.run("restaurants", speech, initial, { editor }) { action, _ -> actions.add(action) } }
        delay(10)
        job.cancel()
        job.join()
        assertEquals(1, actions.size)
    }
}
