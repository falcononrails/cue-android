package io.github.falcononrails.cue

import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowMetrics
import androidx.test.platform.app.InstrumentationRegistry
import io.github.falcononrails.cue.accessibility.EdgeMicHandle
import io.github.falcononrails.cue.accessibility.FloatingOverlayController
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real touch listeners without showing windows or touching another app. */
class DragDismissTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun droppingOnDismissHidesBothControlsAndCancellingDoesNot() {
        val windows = TestWindows(context)
        var taps = 0
        var dismissals = 0
        val edge = EdgeMicHandle(context, windows) { taps++ }
        lateinit var overlay: FloatingOverlayController
        overlay = FloatingOverlayController(context, windows, { taps++ }, {}, {
            dismissals++
            overlay.setUserVisible(false)
            edge.setUserVisible(false)
        })
        overlay.show()
        edge.setUserVisible(true)
        instrumentation.waitForIdleSync()
        val wrapper = windows.views.first() as ViewGroup
        val pill = wrapper.getChildAt(0)
        val handle = windows.views[1]
        fun event(type: Int, x: Float, y: Float) {
            val now = SystemClock.uptimeMillis()
            val ev = MotionEvent.obtain(now, now, type, x, y, 0)
            try { pill.dispatchTouchEvent(ev) } finally { ev.recycle() }
        }
        fun drag(end: Int) = instrumentation.runOnMainSync {
            event(MotionEvent.ACTION_DOWN, 480f, 160f)
            event(MotionEvent.ACTION_MOVE, 430f, 600f)
            val target = windows.views.last()
            assertEquals("Dismiss Cue", target.contentDescription)
            // These offscreen views have their origin at (0,0).
            event(MotionEvent.ACTION_MOVE, target.width / 2f, target.height / 2f)
            assertTrue(target.isSelected)
            event(end, target.width / 2f, target.height / 2f)
        }
        drag(MotionEvent.ACTION_CANCEL)
        assertEquals(0, dismissals)
        assertEquals(View.VISIBLE, handle.visibility)
        drag(MotionEvent.ACTION_UP)
        overlay.hideTemporarily(false)
        edge.hideTemporarily(false)
        instrumentation.waitForIdleSync()
        assertEquals(1, dismissals)
        assertEquals(0, taps)
        assertEquals(View.GONE, wrapper.visibility)
        assertEquals(View.GONE, handle.visibility)
        overlay.setUserVisible(true)
        edge.setUserVisible(true)
        instrumentation.waitForIdleSync()
        assertEquals(View.VISIBLE, wrapper.visibility)
        assertEquals(View.VISIBLE, handle.visibility)
        overlay.remove()
        edge.remove()
    }

    private class TestWindows(context: Context) : WindowManager by context.getSystemService(WindowManager::class.java) {
        val views = mutableListOf<View>()
        @Suppress("DEPRECATION") // This constructor works on API 31.
        override fun getCurrentWindowMetrics() = WindowMetrics(Rect(0, 0, 1080, 2400), WindowInsets.CONSUMED)
        override fun addView(view: View, params: ViewGroup.LayoutParams) {
            views += view
            view.layout(0, 0, params.width.coerceAtLeast(150), params.height.coerceAtLeast(100))
        }
        override fun removeView(view: View) { views.remove(view) }
    }
}
