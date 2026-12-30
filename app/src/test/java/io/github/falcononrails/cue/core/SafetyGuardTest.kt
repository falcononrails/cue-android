package io.github.falcononrails.cue.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SafetyGuardTest {

    private val shopSnapshot = UiSnapshot(
        packageName = "com.example.foodapp",
        screenWidth = 1080,
        screenHeight = 2400,
        nodes = listOf(
            UiNode(1, text = "Pay now €18.50", clickable = true, boundsLeft = 40, boundsTop = 1800, boundsRight = 1040, boundsBottom = 1960),
            UiNode(2, text = "Checkout", clickable = true, boundsLeft = 40, boundsTop = 1980, boundsRight = 1040, boundsBottom = 2120),
            UiNode(3, text = "Valider la commande", clickable = true, boundsLeft = 40, boundsTop = 1600, boundsRight = 1040, boundsBottom = 1760),
            UiNode(4, text = "Send", viewId = "com.example.chat:id/send_button", clickable = true, boundsLeft = 900, boundsTop = 2100, boundsRight = 1050, boundsBottom = 2240),
            UiNode(5, text = "Delete message", clickable = true, boundsLeft = 100, boundsTop = 500, boundsRight = 600, boundsBottom = 600),
            UiNode(6, text = "Photos", clickable = true, boundsLeft = 490, boundsTop = 600, boundsRight = 720, boundsBottom = 700),
        ),
    )

    @Test
    fun `hard blocks english and french payment buttons`() {
        assertEquals(
            SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.TapNode(1), shopSnapshot).verdict,
        )
        assertEquals(
            SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.TapNode(2), shopSnapshot).verdict,
        )
        assertEquals(
            SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.TapNode(3), shopSnapshot).verdict,
        )
    }

    @Test
    fun `hard blocks all actions inside wallet or banking apps`() {
        val walletSnapshot = UiSnapshot(
            packageName = "com.google.android.apps.walletnfcrel",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(UiNode(1, text = "Continue", clickable = true)),
        )
        assertEquals(
            SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.TapNode(1), walletSnapshot).verdict,
        )
        assertEquals(
            SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.LaunchApp("PayPal", "com.paypal.android.p2pmobile"), shopSnapshot).verdict,
        )
    }

    @Test
    fun `hard blocks coordinate tap landing on payment button`() {
        val decision = SafetyGuard.evaluate(
            AgentAction.TapCoordinate(normX = 500, normY = 780, reason = "confirm"),
            shopSnapshot,
        )
        assertEquals(SafetyVerdict.BLOCK_PAYMENT, decision.verdict)
    }

    @Test
    fun `requires countdown confirmation before send and delete`() {
        assertEquals(
            SafetyVerdict.CONFIRM_BEFORE_ACTION,
            SafetyGuard.evaluate(AgentAction.TapNode(4), shopSnapshot).verdict,
        )
        assertEquals(
            SafetyVerdict.CONFIRM_BEFORE_ACTION,
            SafetyGuard.evaluate(AgentAction.TapNode(5), shopSnapshot).verdict,
        )
    }

    @Test
    fun `allows harmless navigation and browsing taps`() {
        assertEquals(
            SafetyVerdict.ALLOW,
            SafetyGuard.evaluate(AgentAction.TapNode(6), shopSnapshot).verdict,
        )
        assertEquals(
            SafetyVerdict.ALLOW,
            SafetyGuard.evaluate(AgentAction.Scroll(ScrollDirection.DOWN), shopSnapshot).verdict,
        )
    }

    @Test
    fun `blocks tapping wallet icon while allowing highlight`() {
        val homeSnapshot = UiSnapshot(
            packageName = "com.google.android.apps.nexuslauncher",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(UiNode(39, text = "Wallet", clickable = true)),
        )
        assertEquals(
            SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.TapNode(39, "Wallet"), homeSnapshot).verdict,
        )
        assertEquals(
            SafetyVerdict.ALLOW,
            SafetyGuard.evaluate(AgentAction.HighlightNode(39, "Wallet"), homeSnapshot).verdict,
        )
    }

    @Test
    fun `confirm a submission except in a known search field`() {
        val action = AgentAction.TypeText("hi", 1, submit = true)
        val field = UiNode(1, hintText = "Message", editable = true)
        val screen = shopSnapshot.copy(nodes = listOf(field))
        assertEquals(SafetyVerdict.CONFIRM_BEFORE_ACTION, SafetyGuard.evaluate(action, screen).verdict)
        val search = screen.copy(nodes = listOf(field.copy(hintText = "Search")))
        assertEquals(SafetyVerdict.ALLOW, SafetyGuard.evaluate(action, search).verdict)
        assertEquals(SafetyVerdict.BLOCK_PAYMENT, SafetyGuard.evaluate(action, screen, "pay now").verdict)
    }

    @Test
    fun `generic target does not bypass a sensitive spoken command`() {
        assertEquals(SafetyVerdict.BLOCK_PAYMENT,
            SafetyGuard.evaluate(AgentAction.TapNode(6), shopSnapshot, "buy now").verdict)
        assertEquals(SafetyVerdict.CONFIRM_BEFORE_ACTION,
            SafetyGuard.evaluate(AgentAction.TapNode(6), shopSnapshot, "delete that photo").verdict)
    }
}
