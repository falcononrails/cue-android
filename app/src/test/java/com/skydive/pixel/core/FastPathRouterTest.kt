package com.skydive.pixel.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastPathRouterTest {

    private val apps = listOf(
        AppEntry("Google Maps", "com.google.android.apps.maps", listOf("maps")),
        AppEntry("Photos", "com.google.android.apps.photos", listOf("google photos", "gallery")),
        AppEntry("YouTube", "com.google.android.youtube", listOf("yt")),
        AppEntry("Settings", "com.android.settings", listOf("parametres")),
    )

    private val restaurantSnapshot = UiSnapshot(
        packageName = "com.google.android.apps.maps",
        screenWidth = 1080,
        screenHeight = 2400,
        nodes = listOf(
            UiNode(1, text = "Search here", clickable = true, editable = true, boundsLeft = 40, boundsTop = 120, boundsRight = 960, boundsBottom = 240),
            UiNode(2, text = "Overview", clickable = true, boundsLeft = 20, boundsTop = 600, boundsRight = 260, boundsBottom = 700),
            UiNode(3, text = "Menu", clickable = true, boundsLeft = 270, boundsTop = 600, boundsRight = 480, boundsBottom = 700),
            UiNode(4, text = "Photos", clickable = true, boundsLeft = 490, boundsTop = 600, boundsRight = 720, boundsBottom = 700),
            UiNode(5, text = "Reviews", clickable = true, boundsLeft = 730, boundsTop = 600, boundsRight = 1000, boundsBottom = 700),
            UiNode(6, text = "Ichiran Ramen", clickable = true, boundsLeft = 40, boundsTop = 900, boundsRight = 1040, boundsBottom = 1120),
            UiNode(7, text = "Afuri Ramen", clickable = true, boundsLeft = 40, boundsTop = 1140, boundsRight = 1040, boundsBottom = 1360),
        ),
    )

    @Test
    fun `open photos taps visible tab instead of launching Google Photos app`() {
        val action = FastPathRouter.route("open photos", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.TapNode)
        assertEquals(4, (action as AgentAction.TapNode).nodeId)
    }

    @Test
    fun `open menu taps menu tab directly`() {
        val action = FastPathRouter.route("open the menu", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.TapNode)
        assertEquals(3, (action as AgentAction.TapNode).nodeId)
    }

    @Test
    fun `open youtube launches app when not on screen`() {
        val action = FastPathRouter.route("open YouTube", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.LaunchApp)
        assertEquals("com.google.android.youtube", (action as AgentAction.LaunchApp).packageName)
    }

    @Test
    fun `visual question escalates straight to Gemma 4 NPU`() {
        val action = FastPathRouter.route("What's the cheapest ramen on this menu?", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.EscalateToVision)
    }

    @Test
    fun `stop and cancel trigger immediate stop`() {
        assertEquals(AgentAction.Stop, FastPathRouter.route("stop", restaurantSnapshot, apps))
        assertEquals(AgentAction.Stop, FastPathRouter.route("Cancel!", restaurantSnapshot, apps))
        assertEquals(AgentAction.Stop, FastPathRouter.route("arrête", restaurantSnapshot, apps))
    }

    @Test
    fun `navigation and scroll commands map deterministically`() {
        assertEquals(AgentAction.Navigate(NavigateTarget.HOME), FastPathRouter.route("go home", restaurantSnapshot, apps))
        assertEquals(AgentAction.Navigate(NavigateTarget.BACK), FastPathRouter.route("back", restaurantSnapshot, apps))
        assertEquals(AgentAction.Scroll(ScrollDirection.DOWN), FastPathRouter.route("scroll down", restaurantSnapshot, apps))
        assertEquals(AgentAction.Scroll(ScrollDirection.UP), FastPathRouter.route("remonte", restaurantSnapshot, apps))
    }

    @Test
    fun `search command populates search field and submits`() {
        val action = FastPathRouter.route("search for shoyu ramen", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.TypeText)
        val type = action as AgentAction.TypeText
        assertEquals("shoyu ramen", type.text)
        assertEquals(1, type.nodeId)
        assertTrue(type.submit)
    }

    @Test
    fun `ordinal command taps first restaurant`() {
        val first = FastPathRouter.route("tap the first restaurant", restaurantSnapshot, apps)
        assertTrue(first is AgentAction.TapNode)
        // Prefers content cards (height >= 120) over compact tabs: Ichiran Ramen (6)
        assertEquals(6, (first as AgentAction.TapNode).nodeId)

        val second = FastPathRouter.route("tap the second ramen", restaurantSnapshot, apps)
        assertTrue(second is AgentAction.TapNode)
        assertEquals(7, (second as AgentAction.TapNode).nodeId)
    }

    @Test
    fun `bare label taps matching clickable tab`() {
        val action = FastPathRouter.route("reviews", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.TapNode)
        assertEquals(5, (action as AgentAction.TapNode).nodeId)
    }

    @Test
    fun `open google photos launches photos app via fast path when not on screen`() {
        val homeSnapshot = UiSnapshot(
            packageName = "com.google.android.apps.nexuslauncher",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = emptyList(),
        )
        val appsWithoutGooglePrefix = listOf(
            AppEntry("Photos", "com.google.android.apps.photos", emptyList()),
        )
        val action = FastPathRouter.route("open google photos", homeSnapshot, appsWithoutGooglePrefix)
        assertTrue(action is AgentAction.LaunchApp)
        assertEquals("com.google.android.apps.photos", (action as AgentAction.LaunchApp).packageName)
    }

    @Test
    fun `detects visual questions and multi-step goals`() {
        assertTrue(FastPathRouter.isVisualQuestionCommand("What's the cheapest ramen on this menu?"))
        assertTrue(!FastPathRouter.isVisualQuestionCommand("open google photos"))
        assertTrue(FastPathRouter.isMultiStepGoal("open maps and search for ramen"))
        assertTrue(!FastPathRouter.isMultiStepGoal("open google photos"))
    }

    @Test
    fun `show me the photos taps visible photos tab`() {
        val action = FastPathRouter.route("Show me the photos", restaurantSnapshot, apps)
        assertTrue(action is AgentAction.TapNode)
        assertEquals(4, (action as AgentAction.TapNode).nodeId)
    }

    @Test
    fun `system info questions route to instant system query`() {
        assertEquals(
            AgentAction.SystemQuery(SystemQueryKind.ANDROID_VERSION),
            FastPathRouter.route("What Android version is this?", restaurantSnapshot, apps),
        )
        assertEquals(
            AgentAction.SystemQuery(SystemQueryKind.BATTERY),
            FastPathRouter.route("What's my battery level?", restaurantSnapshot, apps),
        )
        assertEquals(
            AgentAction.SystemQuery(SystemQueryKind.BATTERY),
            FastPathRouter.route("What's my battery?", restaurantSnapshot, apps),
        )
        assertEquals(
            AgentAction.SystemQuery(SystemQueryKind.TIME),
            FastPathRouter.route("What time is it?", restaurantSnapshot, apps),
        )
        assertEquals(
            AgentAction.SystemQuery(SystemQueryKind.DATE),
            FastPathRouter.route("What's the date today?", restaurantSnapshot, apps),
        )
    }
}
