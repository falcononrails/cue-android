package io.github.falcononrails.cue.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GalleryTest {
    private val first = UiNode(1, contentDescription = "Menu photo number 1", className = "android.widget.ImageView",
        packageName = "guide", boundsLeft = 42, boundsTop = 753, boundsRight = 336, boundsBottom = 1047, clickable = true)
    private val second = first.copy(id = 2, contentDescription = "Menu photo number 2", boundsLeft = 357, boundsRight = 651)
    private val overflow = first.copy(id = 3, contentDescription = "Overflow menu", className = "android.widget.Button")
    private val grid = UiSnapshot("guide", 1080, 2410, listOf(overflow, second, first))
    private val pager = UiNode(5, packageName = "guide", viewId = "lightbox_view_pager", boundsRight = 1080,
        boundsBottom = 2410, scrollable = true, horizontalScroll = true)
    private val viewer = grid.copy(nodes = listOf(overflow, pager))
    private val goal = "Can you click the first menu picture and scroll horizontally?"
    private fun parse(text: String, screen: UiSnapshot = grid) =
        SpokenTask.parse(text, { screen }, { emptyList() })

    @Test fun opensOnePreviewThenWaitsForViewer() = runBlocking {
        var reads = 0
        val actions = mutableListOf<AgentAction>()
        val runner = ScreenTasks({ if (++reads == 1) grid else viewer }) { action, screen ->
            assertEquals(if (actions.isEmpty()) grid else viewer, screen)
            actions.add(action)
        }
        runner.run(checkNotNull(parse(goal)), goal, grid)
        assertEquals(listOf(AgentAction.TapNode(1, first.displayLabel()), AgentAction.Scroll(ScrollDirection.RIGHT)), actions)
    }

    @Test fun changedAppOrFailedTapEndsSequence() = runBlocking {
        for (ok in listOf(false, true)) {
            var count = 0
            val runner = ScreenTasks({ viewer.copy(packageName = "other") }) { action, _ ->
                assertTrue(action is AgentAction.TapNode)
                count++
                ok
            }
            runner.run(checkNotNull(parse(goal)), goal, grid)
            assertEquals(1, count)
        }
    }

    @Test fun noGuessingMissingOrUnsafePreviews() {
        for (bad in listOf(overflow, first.copy(contentDescription = "Delete menu photo"),
            first.copy(enabled = false), first.copy(checkable = true), first.copy(packageName = "other"))) {
            assertTrue(parse(goal, grid.copy(nodes = listOf(bad))) is SpokenTask.Clarify)
        }
        assertNull(parse("What happens when I scroll?", viewer))
        assertNull(parse("Call.", viewer))
        assertNull(parse("don't scroll", viewer))
        assertNull(parse("A new scroll.", grid))
        assertNull(parse("Type next photo", viewer))
    }

    @Test fun pagingIsScopedToTheViewer() {
        for (text in listOf("scroll", "Can you scroll?", "A new scroll.", "next", "show me the next image",
            "Swipe left", "Scroll right again", "scroll to the right", "scroll horizontally")) {
            assertEquals(text, ScrollDirection.RIGHT, (parse(text, viewer) as SpokenTask.BrowsePhotos).direction)
        }
        for (text in listOf("previous photo", "previous", "scroll left", "swipe right")) {
            assertEquals(text, ScrollDirection.LEFT, (parse(text, viewer) as SpokenTask.BrowsePhotos).direction)
        }
        val strip = viewer.copy(nodes = listOf(pager.copy(boundsBottom = 510)))
        val tabs = viewer.copy(nodes = listOf(pager.copy(viewId = "view_pager")))
        for (screen in listOf(grid, strip, tabs)) {
            assertNull(parse("scroll", screen))
            assertTrue(parse("next", screen) is SpokenTask.Transport)
        }
        assertNull(parse("scroll down", viewer))
        assertTrue(parse("next song", viewer) is SpokenTask.Transport)
        assertEquals(AgentAction.Scroll(ScrollDirection.RIGHT), FastPathRouter.route("scroll right again", grid))
        assertEquals(AgentAction.Scroll(ScrollDirection.RIGHT), FastPathRouter.route("scroll sideways", grid))
    }

    @Test fun worksWithOtherLabelsAndDirections() {
        val listing = grid.copy(nodes = listOf(first.copy(contentDescription = "Room image 1"),
            second.copy(contentDescription = "Room image 2")))
        val task = parse("Show me the second room photo then swipe right", listing) as SpokenTask.BrowsePhotos
        assertEquals(2, task.open?.nodeId)
        assertEquals(ScrollDirection.LEFT, task.direction)
    }
}
