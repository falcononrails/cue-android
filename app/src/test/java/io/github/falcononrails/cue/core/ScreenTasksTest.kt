package io.github.falcononrails.cue.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ScreenTasksTest {
    private val reader = AppEntry("Reader", "books")
    private val music = AppEntry("Music Box", "player")
    private val mail = AppEntry("Inbox", "mail")
    private val taxi = AppEntry("City Cars", "cars")
    private val apps = listOf(reader, mail, taxi, music, music.copy(packageName = "stock", preinstalled = true))
    private val home = UiSnapshot("home", 1080, 2400, emptyList())
    private val avatar = UiNode(1, contentDescription = "Signed in as Sam (sam@example.org)\nAccount and settings.",
        packageName = "mail", clickable = true)
    private val inbox = home.copy(packageName = "mail", nodes = listOf(avatar))
    private val heading = avatar.copy(contentDescription = "Signed in as Sam (sam@example.org) Collapse account list")
    private fun option(id: Int) = UiNode(id, text = "option$id@example.org", packageName = "mail",
        clickable = true, boundsTop = id * 56, viewId = "id/secondary_account_information",
        clickDepth = 2, path = listOf(2, id, 1))
    private val picker = inbox.copy(nodes = listOf(heading, option(3), option(2), option(2).copy(id = 4),
        option(5).copy(text = "sam@example.org"), option(6).copy(text = "Add account")))

    private fun parse(text: String, screen: UiSnapshot = home) = SpokenTask.parse(text, { screen }, { apps })

    @Test fun searchKeepsTheOriginalQueryAndOnlyTheNamedApp() {
        for (command in listOf(
            "Open Reader and search for cafés in Lyon.",
            "Could you look up cafés in Lyon in Reader?",
            "Search Reader for cafés in Lyon", "Find cafés in Lyon using Reader",
        )) {
            val task = parse(command) as SpokenTask.Search
            assertEquals(command, reader, task.app)
            assertEquals(command, "cafés in Lyon", task.query)
        }
        assertNull(parse("Show me Reader"))
        assertNull(parse("Where's battery saver in Settings?"))
        assertNull(parse("Type search for music in Reader"))
        assertNull(parse("What time does my train arrive?"))
        assertTrue(FastPathRouter.route("What time does my train arrive?", home) is AgentAction.EscalateToVision)
    }

    @Test fun musicUsesTheFullAppNameAndSeparateTransportCommands() {
        for (speech in listOf("Play Blue Sky on Music Box", "Open Music Box and play Blue Sky")) {
            val task = parse(speech) as SpokenTask.Play
            assertEquals(music, task.app)
            assertEquals("Blue Sky", task.query)
        }
        assertEquals("", (parse("Play a song on Music Box") as SpokenTask.Play).query)
        assertEquals(SpokenTask.Key.NEXT, (parse("Can you skip to the next song?") as SpokenTask.Transport).key)
        assertEquals(SpokenTask.Key.PREVIOUS, (parse("previous track") as SpokenTask.Transport).key)
        assertEquals(SpokenTask.Key.PAUSE, (parse("pause the music") as SpokenTask.Transport).key)
        assertEquals(SpokenTask.Key.RESUME, (parse("resume playback") as SpokenTask.Transport).key)
        assertNull(parse("What's playing?"))
        assertNull(parse("Play Store"))
        assertNull(parse("next page"))
    }

    @Test fun aPickerRequiresEvidenceAndExcludesTheHeader() {
        assertEquals(avatar, AccountPicker.opener(inbox))
        assertEquals("sam@example.org", AccountPicker.identity(avatar))
        assertTrue(AccountPicker.choices(inbox.copy(nodes = listOf(avatar, option(2)))).isEmpty())
        assertEquals(listOf(2, 3), AccountPicker.choices(picker).map { it.id })
        assertNull(parse("the second one", inbox))
        assertEquals(1, (parse("the second one", picker) as SpokenTask.Accounts).index)
        assertNull((parse("Switch to my other email", picker) as SpokenTask.Accounts).index)
        assertEquals(mail, (parse("Show me all my connected Inbox accounts") as SpokenTask.Accounts).app)
        assertEquals(1, (parse("Switch to my second Inbox") as SpokenTask.Accounts).index)
        assertNull(parse("Open the second email", inbox))
    }

    @Test fun switchRechecksTheRowAndNewActiveAccountWithoutEchoingAddresses() = runTest {
        var current = home
        val taps = mutableListOf<Int>()
        val runner = ScreenTasks({ current }) { action, _ ->
            current = when (action) {
                is AgentAction.LaunchApp -> inbox
                is AgentAction.TapNode -> {
                    taps.add(action.nodeId)
                    if (action.nodeId == 1) picker
                    else inbox.copy(nodes = listOf(avatar.copy(contentDescription = "Signed in (option3@example.org)")))
                }
                else -> error("Unexpected action")
            }
            true
        }
        val speech = "Switch to the second Inbox account"
        val answer = runner.run(checkNotNull(parse(speech)), speech, home)
        assertEquals(listOf(1, 3), taps)
        assertEquals("Switched to account 2.", answer)
    }

    @Test fun neverGuessAnAccountIfTheListChangesOrThePositionIsMissing() = runTest {
        val changed = picker.copy(nodes = listOf(heading, option(2), option(4)))
        val runner = ScreenTasks({ changed }) { _, _ -> error("Unexpected tap") }
        for (speech in listOf("Switch accounts", "second one", "fourth one", "show all accounts")) {
            assertFalse(runner.run(checkNotNull(parse(speech, picker)), speech, picker).contains('@'))
        }
    }

    @Test fun repeatedLinePairsAreOnlyUsedForAPointer() = runTest {
        val w = 600
        val h = 1200
        val pixels = IntArray(w * h)
        assertTrue(RowBands.centers(w, h, pixels).isEmpty())
        for (row in 0..4) for (line in listOf(0, 29)) {
            val top = 300 + row * 85 + line
            for (y in top..top + 16) for (x in 115..290 step 4) pixels[y * w + x] = -1
        }
        val rows = RowBands.centers(w, h, pixels)
        assertEquals(5, rows.size)
        val blank = inbox.copy(nodes = emptyList(), windowId = 3)
        val session = ScreenTasks.AccountDialog().also { it.remember(blank) }
        val actions = mutableListOf<AgentAction>()
        val runner = ScreenTasks({ blank }, session, { rows }) { action, _ -> actions.add(action) }
        runner.run(SpokenTask.Accounts(null, 1), "second one", blank)
        assertEquals(1, actions.size)
        assertEquals(rows[1] * 1000 / blank.screenHeight, (actions.single() as AgentAction.HighlightCoordinate).normY)
        assertFalse(session.matches(blank.copy(windowId = 4)))
    }

    @Test fun noGuessingAfterAWindowChangeOrUnverifiedPlayRequest() = runTest {
        val player = home.copy(packageName = music.packageName,
            nodes = listOf(UiNode(1, contentDescription = "Play other music", clickable = true, packageName = music.packageName)))
        val query = "Play Blue Sky on Music Box"
        val runner = ScreenTasks({ player }, request = { _, _, _ -> true }) { _, _ -> error("Unrelated tap") }
        val answer = runner.run(checkNotNull(parse(query)), query, player)
        assertNotEquals("Playing", answer)
        val changed = ScreenTasks({ home }, request = { _, _, _ -> true }) { _, _ -> error("Changed app") }
        assertNotEquals("Playing", changed.run(checkNotNull(parse(query)), query, player))
    }

    @Test fun travelStopsAtTheDestinationBox() = runTest {
        val where = UiNode(7, text = "Where to?", packageName = "cars", clickable = true)
        val editor = where.copy(editable = true)
        val start = home.copy(packageName = "cars", nodes = listOf(where))
        val actions = mutableListOf<AgentAction>()
        var current = start
        val runner = ScreenTasks({ current }) { action, _ ->
            actions += action
            current = start.copy(nodes = listOf(
                if (action is AgentAction.TypeText) editor.copy(text = action.text) else editor,
                where.copy(id = 8, text = "Confirm ride"),
            ))
            true
        }
        val speech = "Could you book a ride to Central Station on City Cars?"
        val task = parse(speech) as SpokenTask.Trip
        assertEquals(taxi, task.app)
        runner.run(task, speech, start)
        assertEquals(listOf(AgentAction.TapNode(7), AgentAction.TypeText("Central Station", 7, false)), actions)
        for (label in listOf("Confirm pickup", "Request UberX", "Confirm trip", "Book now")) {
            val payment = start.copy(nodes = listOf(where.copy(text = label)))
            assertEquals(label, SafetyVerdict.BLOCK_PAYMENT, SafetyGuard.evaluate(AgentAction.TapNode(7), payment).verdict)
        }
        assertNull(parse("You book a writing over."))
        assertTrue(FastPathRouter.isUnresolvedPhrase("You book a writing over."))
    }
}
