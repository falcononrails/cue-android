package io.github.falcononrails.cue

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.github.falcononrails.cue.accessibility.CueAccessibilityService
import io.github.falcononrails.cue.agent.AgentOrchestrator
import io.github.falcononrails.cue.core.PointStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt in with -e pointLabel <label> on a static screen with one matching control,
 * away from the edges. Bind Cue during the first 20 s of instrumentation.
 * Exercise the actual window compositor, including any cutout or system bar offsets.
 */
class HighlightAlignmentTest {
    @Test fun circleMatchesScreenBounds() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val label = args.getString("pointLabel").orEmpty()
        assumeTrue(label.isNotBlank())
        val device = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val service = withTimeout(20_000L) {
            while (CueAccessibilityService.getInstance() == null) delay(100)
            checkNotNull(CueAccessibilityService.getInstance())
        }
        val overlayVisible = AgentOrchestrator.getInstance(service).uiState.value.overlayVisible
        try {
            service.setOverlayVisible(false)
            delay(1800)
            val frame = service.captureUiSnapshot()
            val node = frame.nodes.single { it.displayLabel() == label }
            val before = checkNotNull(device.takeScreenshot())
            try {
                suspend fun verify(kind: String, x: Float, y: Float) {
                    delay(1350)
                    val after = checkNotNull(device.takeScreenshot())
                    val area = try { changes(before, after) } finally { after.recycle() }
                    Log.i("CueAlignment", "$kind expected=$x,$y drawn=$area")
                    check(!area.isEmpty) { "$kind not drawn" }
                    assertEquals(x, area.exactCenterX(), 2f)
                    assertEquals(y, area.exactCenterY(), 2f)
                }
                check(service.showHighlightNode(node.id, frame, PointStyle.CIRCLE))
                verify("circle", node.centerX(), node.centerY())
                // Start each new effect while the previous animation is still running.
                check(service.showHighlightNode(node.id, frame, PointStyle.UNDERLINE))
                verify("underline", node.centerX(), node.boundsBottom.toFloat())
                check(service.showHighlightNormalized(500, 500))
                verify("normalized", before.width / 2f, before.height / 2f)
            } finally {
                before.recycle()
            }
        } finally {
            service.setOverlayVisible(overlayVisible)
        }
    }

    private fun changes(before: Bitmap, after: Bitmap): Rect {
        val area = Rect()
        val a = IntArray(before.width)
        val b = IntArray(before.width)
        // Exclude the status bar clock, gesture bar and edge handle.
        for (y in before.height / 20 until before.height * 19 / 20) {
            before.getPixels(a, 0, a.size, 0, y, a.size, 1)
            after.getPixels(b, 0, b.size, 0, y, b.size, 1)
            for (x in a.size / 10 until a.size * 9 / 10) {
                if (a[x] != b[x]) area.union(x, y, x + 1, y + 1)
            }
        }
        return area
    }
}
