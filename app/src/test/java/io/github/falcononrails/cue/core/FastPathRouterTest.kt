package io.github.falcononrails.cue.core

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
    fun `show me points to a visible tab`() {
        val action = FastPathRouter.route("Show me the photos", restaurantSnapshot, apps)
        assertEquals(AgentAction.HighlightNode(4, "Photos"), action)
    }

    @Test
    fun `show me never launches installed apps even when the icon is missing`() {
        val launcher = restaurantSnapshot.copy(packageName = "demo.launcher",
            nodes = listOf(UiNode(9, contentDescription = "Chrome", clickable = true)))
        val chrome = listOf(AppEntry("Chrome", "com.android.chrome"))
        for (command in listOf("Show me Chrome", "Um, could you please show me the Chrome app?", "Underline Chrome")) {
            assertEquals(AgentAction.HighlightNode(9, "Chrome"), FastPathRouter.route(command, launcher, chrome))
            assertTrue(FastPathRouter.isHighlightCommand(command))
            assertTrue(!FastPathRouter.isVisualQuestionCommand(command))
            assertTrue(FastPathRouter.route(command, launcher.copy(nodes = emptyList()), chrome) is AgentAction.EscalateToVision)
        }
        assertTrue(FastPathRouter.route("Open Chrome", launcher, chrome) is AgentAction.LaunchApp)
    }

    @Test
    fun `more results advances the current list even with speech fillers and punctuation`() {
        for (command in listOf("Mm, can you scroll and show me more restaurants?", "Scroll show me more results",
            "Show me more recipes", "Show more", "Could you scroll for more photos?", "Montre-moi la suite")) {
            assertEquals(command, AgentAction.Scroll(ScrollDirection.DOWN, true),
                FastPathRouter.route(command, { error("Unnecessary lookup") }, { error("Unexpected launch") }))
            assertTrue(!FastPathRouter.isHighlightCommand(command))
            assertTrue(!FastPathRouter.isVisualQuestionCommand(command))
        }
        assertEquals(AgentAction.Scroll(ScrollDirection.DOWN), FastPathRouter.route("Mm, can you scroll?", restaurantSnapshot))
        assertEquals(AgentAction.Scroll(ScrollDirection.UP), FastPathRouter.route("Uh, please scroll up a little.", restaurantSnapshot))
        assertTrue(FastPathRouter.route("What happens when I scroll?", restaurantSnapshot) is AgentAction.EscalateToVision)
        assertEquals(AgentAction.TypeText("show me more", 1), FastPathRouter.route("type show me more", restaurantSnapshot))
    }

    @Test
    fun `a large horizontal carousel takes priority over a scrolling page but a toolbar does not`() {
        val page = UiNode(1, packageName = "shop", scrollable = true, boundsRight = 1080, boundsBottom = 2400)
        val row = page.copy(id = 2, horizontalScroll = true, boundsTop = 500, boundsBottom = 1400)
        val bar = row.copy(id = 3, boundsTop = 50, boundsBottom = 160)
        val screen = UiSnapshot("shop", 1080, 2400, listOf(page, row, bar))
        assertEquals(row, screen.moreResultsTarget())
        assertEquals(page, screen.copy(nodes = listOf(page, bar)).moreResultsTarget())
        assertEquals(null, screen.copy(nodes = listOf(bar)).moreResultsTarget())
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

    @Test
    fun `circle wallet icon highlights node without escalating to qa`() {
        val homeSnapshot = UiSnapshot(
            packageName = "com.google.android.apps.nexuslauncher",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(
                UiNode(39, text = "Wallet", clickable = true, boundsLeft = 560, boundsTop = 1200, boundsRight = 760, boundsBottom = 1400),
            ),
        )
        val action = FastPathRouter.route("Can you circle the wallet icon?", homeSnapshot, apps)
        assertEquals(AgentAction.HighlightNode(39, "Wallet"), action)
        assertTrue(!FastPathRouter.isVisualQuestionCommand("Can you circle the wallet icon?"))
    }

    @Test
    fun `where is network setting highlights setting node instead of qa`() {
        val settingsSnapshot = UiSnapshot(
            packageName = "com.android.settings",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(
                UiNode(10, text = "Network & internet", clickable = true, boundsLeft = 40, boundsTop = 400, boundsRight = 1040, boundsBottom = 560),
            ),
        )
        val action = FastPathRouter.route("Where is the network setting?", settingsSnapshot, apps)
        assertEquals(AgentAction.HighlightNode(10, "Network & internet"), action)
        assertTrue(!FastPathRouter.isVisualQuestionCommand("Where is the network setting?"))
    }

    @Test
    fun `polite prefix open youtube launches app`() {
        val action = FastPathRouter.route("Can you open YouTube?", restaurantSnapshot, apps)
        assertEquals(AgentAction.LaunchApp("YouTube", "com.google.android.youtube"), action)
    }

    @Test
    fun `alarm and timer commands parse deterministically`() {
        assertEquals(
            AgentAction.SetAlarm(null, null),
            FastPathRouter.route("Set up an alarm.", restaurantSnapshot, apps),
        )
        assertEquals(
            AgentAction.SetAlarm(7, 30),
            FastPathRouter.route("Set an alarm for 7:30 am", restaurantSnapshot, apps),
        )
        assertEquals(
            AgentAction.SetTimer(300),
            FastPathRouter.route("Set a timer for 5 minutes", restaurantSnapshot, apps),
        )
    }

    @Test
    fun `open weather app on launcher prefers launching app over tapping group`() {
        val launcherSnapshot = UiSnapshot(
            packageName = "com.google.android.apps.nexuslauncher",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(
                UiNode(12, text = "Weather", clickable = true, boundsLeft = 40, boundsTop = 300, boundsRight = 320, boundsBottom = 580),
            ),
        )
        val appsWithWeather = apps + AppEntry("Weather", "com.google.android.apps.weather", listOf("pixel weather", "google weather"))
        val action = FastPathRouter.route("open weather app", launcherSnapshot, appsWithWeather)
        assertEquals(AgentAction.LaunchApp("Weather", "com.google.android.apps.weather"), action)
    }

    @Test
    fun `screen independent routes perform no lookups`() {
        for (command in listOf("stop", "back", "scroll down", "what time is it?", "battery",
            "set a timer for 10 minutes", "what is on my screen?")) {
            FastPathRouter.route(command, { error("Unnecessary screen read: $command") },
                { error("Unnecessary app scan: $command") })
        }
        assertEquals(AgentAction.LaunchApp("Photos", "com.google.android.apps.photos"),
            FastPathRouter.route("Open Photos app", { error("Unnecessary screen read") }, { apps }))
    }

    @Test
    fun `visible tabs take one snapshot and skip installed apps`() {
        var reads = 0
        val action = FastPathRouter.route("open photos", { reads++; restaurantSnapshot }, { error("App scan") })
        assertEquals(1, reads)
        assertEquals(AgentAction.TapNode(4, "Photos"), action)
    }

    @Test
    fun `search never submits to an unrelated chat field`() {
        val chat = restaurantSnapshot.copy(nodes = listOf(UiNode(1, hintText = "Message", editable = true)))
        assertTrue(FastPathRouter.route("search for ramen", chat) is AgentAction.EscalateToVision)
        val french = chat.copy(nodes = listOf(UiNode(2, hintText = "Rechercher", editable = true)))
        assertEquals(AgentAction.TypeText("ramen", 2, true), FastPathRouter.route("cherche ramen", french))
    }

    @Test
    fun `accents and voice typos still work`() {
        assertEquals(AgentAction.LaunchApp("Settings", "com.android.settings"),
            FastPathRouter.route("ouvre paramètres", restaurantSnapshot, apps))
        assertEquals(AgentAction.TapNode(4, "Photos"), FastPathRouter.route("tap phots", restaurantSnapshot))
    }
}
