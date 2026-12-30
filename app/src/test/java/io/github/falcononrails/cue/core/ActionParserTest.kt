package io.github.falcononrails.cue.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionParserTest {

    @Test
    fun `parses clean tap_id json`() {
        val action = ActionParser.parse("""{"action":"tap_id","id":12,"reason":"Open Menu"}""")
        assertEquals(AgentAction.TapNode(12, "Open Menu"), action)
    }

    @Test
    fun `parses fenced json with thought block stripped`() {
        val raw = """
            <thought>The user wants the cheapest ramen. I see Shoyu Ramen is ¥980.</thought>
            ```json
            {"action":"answer","text":"The cheapest ramen is Shoyu Ramen at ¥980."}
            ```
        """.trimIndent()
        val action = ActionParser.parse(raw)
        assertEquals(AgentAction.Answer("The cheapest ramen is Shoyu Ramen at ¥980."), action)
    }

    @Test
    fun `rejects coordinates outside the screen`() {
        val action = ActionParser.parse("""{"action":"tap_xy","x":1200,"y":-15,"reason":"edge"}""")
        assertTrue(action is AgentAction.Answer)
    }

    @Test
    fun `parses type action with submit flag`() {
        val action = ActionParser.parse("""{"action":"type","id":4,"text":"ramen","submit":true}""")
        assertEquals(AgentAction.TypeText("ramen", nodeId = 4, submit = true), action)
    }

    @Test
    fun `falls back to answer on plain text output`() {
        val action = ActionParser.parse("Miso Ramen is ¥1,050 and Shoyu Ramen is ¥980.")
        assertTrue(action is AgentAction.Answer)
        assertEquals("Miso Ramen is ¥1,050 and Shoyu Ramen is ¥980.", (action as AgentAction.Answer).text)
    }

    @Test
    fun `parses blocked action json`() {
        val action = ActionParser.parse("""{"action":"blocked","reason":"Payment actions are disabled."}""")
        assertEquals(AgentAction.Blocked("Payment actions are disabled."), action)
    }

    @Test
    fun `falls back to answer on malformed json`() {
        val raw = """{"action":"tap_id", broken"""
        val action = ActionParser.parse(raw)
        assertTrue(action is AgentAction.Answer)
        assertEquals(raw, (action as AgentAction.Answer).text)
    }

    @Test
    fun `parses circle_id and circle_xy actions`() {
        assertEquals(
            AgentAction.HighlightNode(39, "Wallet"),
            ActionParser.parse("""{"action":"circle_id","id":39,"reason":"Wallet"}"""),
        )
        assertEquals(
            AgentAction.HighlightCoordinate(500, 400, "icon"),
            ActionParser.parse("""{"action":"circle_xy","x":500,"y":400,"reason":"icon"}"""),
        )
    }

    @Test
    fun `compact responses require exactly one positive integer id`() {
        assertEquals(AgentAction.TapNode(6), ActionParser.parse("""{"tap":6}"""))
        assertEquals(AgentAction.HighlightNode(2), ActionParser.parse("""{"circle":2}"""))
        for (text in listOf(
            """{"tap":1,"circle":2}""", """{"tap":1.5}""", """{"tap":-2}""",
            """{"action":"navigate","target":"somewhere"}""", """{"action":"scroll"}""",
            """Example: {"tap":5}""", """{"tap":1} {"tap":2}""",
        )) assertTrue(text, ActionParser.parse(text) is AgentAction.Answer)
    }

    @Test
    fun `a model cannot turn a question or highlight into a tap`() {
        val tap = """{"tap":5}"""
        assertTrue(ActionParser.forGoal(tap, true, false) is AgentAction.Answer)
        assertEquals(AgentAction.HighlightNode(5), ActionParser.forGoal(tap, false, true))
        assertTrue(ActionParser.forGoal("""{"action":"launch_app","app":"Maps"}""", false, true) is AgentAction.Answer)
    }
}
