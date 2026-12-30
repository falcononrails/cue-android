package io.github.falcononrails.cue.core

import org.junit.Assert.*
import org.junit.Test

class PointRequestTest {
    private val controls = listOf(
        UiNode(1, text = "Screen timeout", clickable = true),
        UiNode(2, text = "NFC", enabled = false),
        UiNode(3, contentDescription = "Send", clickable = true),
        UiNode(4, text = "Cancel", clickable = true),
        UiNode(5, text = "180 calories"),
        UiNode(6, text = "Delete", clickable = true),
        UiNode(7, text = "Watercolor", clickable = true),
    )
    private val screen = UiSnapshot("any.app", 1080, 2400, controls)

    @Test fun locationQuestionsOnlyPointAcrossApps() {
        val cases = mapOf(
            "Show me the screen timeout setting" to 1,
            "Where can I find the screen timeout option?" to 1,
            "Can you show me where the screen timeout is?" to 1,
            "Where do I change screen timeout?" to 1,
            "Can you show me where I can change the screen timeout?" to 1,
            "Where's the setting for screen timeout?" to 1,
            "Where is NFC?" to 2,
            "Where’s the N.F.C. toggle in Settings?" to 2,
            "Where in Settings is N F C?" to 2,
            "Where on this screen is NFC?" to 2,
            "Show me where to enable NFC" to 2,
            "Où se trouve le NFC ?" to 2,
            "Where is the Send button?" to 3,
            "Show me Cancel" to 4,
            "Point to 180 calories" to 5,
            "Highlight Delete" to 6,
            "How do I find the Watercolor tab?" to 7,
        )
        for ((command, expected) in cases) {
            val result = FastPathRouter.route(command, { screen }, { error("App list requested") })
            assertEquals(command, expected, (result as? AgentAction.HighlightNode)?.nodeId)
            assertFalse(command, FastPathRouter.isVisualQuestionCommand(command))
        }
        assertEquals(AgentAction.Stop, FastPathRouter.route("cancel", screen))
        assertFalse(FastPathRouter.isStopCommand("Show me Cancel"))
        assertEquals(AgentAction.TapNode(3, "Send"), FastPathRouter.route("tap send", screen))
    }

    @Test fun unrelatedShortWordsAreNotTargets() {
        val other = screen.copy(nodes = listOf(UiNode(9, text = "NFL"), UiNode(10, text = "NFC", packageName = "another.app")))
        assertTrue(FastPathRouter.route("Where's NFC?", other) is AgentAction.EscalateToVision)
    }

    @Test fun scopeAndFallbackStayAttachedToTheRequest() {
        val command = "Where can I find the screen timeout setting in Android Settings?"
        val request = checkNotNull(FastPathRouter.pointRequest(command))
        assertEquals("screen timeout", request.subject)
        assertTrue(request.inSettings)
        assertFalse(request.visibleOnly)
        assertTrue(checkNotNull(FastPathRouter.pointRequest("Show me Wallet on this screen")).visibleOnly)
        assertTrue(checkNotNull(FastPathRouter.pointRequest("Circle Wallet")).visibleOnly)
        assertEquals(PointStyle.CIRCLE, FastPathRouter.pointRequest("Circle Wallet")?.style)
        assertEquals(PointStyle.UNDERLINE, FastPathRouter.pointRequest("Underline NFC")?.style)
        assertFalse(checkNotNull(FastPathRouter.pointRequest("Where do I turn on NFC?")).visibleOnly)
        assertNull(FastPathRouter.pointRequest("Show me more places"))
        assertNull(FastPathRouter.pointRequest("Type where is NFC"))
        assertFalse(FastPathRouter.isHighlightCommand("open Settings"))
    }
}
