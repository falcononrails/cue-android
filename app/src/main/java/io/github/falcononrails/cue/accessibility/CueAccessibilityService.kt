package io.github.falcononrails.cue.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import io.github.falcononrails.cue.agent.AgentOrchestrator
import io.github.falcononrails.cue.core.AgentAction
import io.github.falcononrails.cue.core.Gallery
import io.github.falcononrails.cue.core.AgentUiState
import io.github.falcononrails.cue.core.NavigateTarget
import io.github.falcononrails.cue.core.PointStyle
import io.github.falcononrails.cue.core.RowBands
import io.github.falcononrails.cue.core.ScrollDirection
import io.github.falcononrails.cue.core.UiSnapshot
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

class CueAccessibilityService : AccessibilityService() {

    private var overlay: FloatingOverlayController? = null
    private var edgeMicHandle: EdgeMicHandle? = null
    private var actionOverlay: ScreenActionOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef.set(this)
        _isConnected.value = true

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        actionOverlay = ScreenActionOverlay(this, wm).also { it.attach() }

        val orchestrator = AgentOrchestrator.getInstance(applicationContext)
        val initialState = orchestrator.uiState.value
        overlay = FloatingOverlayController(
            context = this,
            windowManager = wm,
            onMicTap = { orchestrator.toggleVoiceCapture() },
            onStopTap = { orchestrator.stopNow("Stopped") },
            onDismiss = {
                orchestrator.stopNow()
                orchestrator.clearAnswer()
                orchestrator.setOverlayVisible(false)
                actionOverlay?.clearImmediately()
            },
            onDismissAnswer = { orchestrator.clearAnswer() },
        ).also {
            if (initialState.overlayVisible) {
                it.show()
                it.render(initialState)
            }
        }
        edgeMicHandle = EdgeMicHandle(
            context = this,
            windowManager = wm,
            onMicTap = { orchestrator.toggleVoiceCapture() },
        ).also {
            it.setUserVisible(initialState.overlayVisible)
            it.attach()
            it.render(initialState)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Pulled on-demand for near-zero idle CPU/battery usage.
    }

    override fun onInterrupt() {
        AgentOrchestrator.getInstance(applicationContext).stopNow("Accessibility interrupted")
    }

    override fun onDestroy() {
        actionOverlay?.remove()
        actionOverlay = null
        edgeMicHandle?.remove()
        edgeMicHandle = null
        overlay?.remove()
        overlay = null
        if (instanceRef.compareAndSet(this, null)) {
            _isConnected.value = false
            val agent = AgentOrchestrator.getInstance(applicationContext)
            if (agent.uiState.value.listeningSessionActive) agent.stopNow("Accessibility disconnected")
        }
        super.onDestroy()
    }

    fun updateOverlayState(state: AgentUiState) {
        overlay?.render(state)
        edgeMicHandle?.render(state)
    }

    fun setOverlayVisible(visible: Boolean) {
        overlay?.setUserVisible(visible)
        edgeMicHandle?.setUserVisible(visible)
    }

    fun screenSize(): Pair<Int, Int> {
        val metrics = resources.displayMetrics
        return metrics.widthPixels.coerceAtLeast(1) to metrics.heightPixels.coerceAtLeast(1)
    }

    fun captureUiSnapshot(): UiSnapshot {
        val (w, h) = screenSize()
        return AccessibilityTreeExtractor.extract(
            root = rootInActiveWindow,
            screenWidth = w,
            screenHeight = h,
            ignoredPackage = packageName,
        )
    }

    suspend fun captureScreenshotBitmap(): Bitmap? {
        actionOverlay?.clearImmediately()
        overlay?.hideTemporarily(true)
        edgeMicHandle?.hideTemporarily(true)
        return try {
            delay(35L)
            withTimeoutOrNull(2_000L) {
                suspendCancellableCoroutine { cont ->
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        Dispatchers.Default.asExecutor(),
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val bitmap = try {
                                    if (!cont.isActive) return
                                    val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                    try {
                                        hw?.copy(Bitmap.Config.ARGB_8888, false)
                                    } finally {
                                        hw?.recycle()
                                    }
                                } catch (_: Exception) {
                                    null
                                } finally {
                                    buffer.close()
                                }
                                cont.resume(bitmap) { _, value, _ -> value?.recycle() }
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        },
                    )
                }
            }
        } finally {
            overlay?.hideTemporarily(false)
            edgeMicHandle?.hideTemporarily(false)
        }
    }

    internal suspend fun pickerRows(screen: UiSnapshot): List<Int> {
        val frame = captureScreenshotBitmap() ?: return emptyList()
        return try {
            val w = frame.width
            val h = frame.height
            if (w != screen.screenWidth || h != screen.screenHeight) return emptyList()
            val pixels = IntArray(w * h)
            frame.getPixels(pixels, 0, w, 0, 0, w, h)
            RowBands.centers(w, h, pixels)
        } finally {
            frame.recycle()
        }
    }

    suspend fun executeTap(x: Float, y: Float, bounds: RectF? = null): Boolean {
        val (w, h) = screenSize()
        val cx = x.coerceIn(1f, (w - 1).toFloat())
        val cy = y.coerceIn(1f, (h - 1).toFloat())
        actionOverlay?.showTap(cx, cy, bounds)
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSuspend(gesture)
    }

    suspend fun executeTapNormalized(normX: Int, normY: Int, snapshot: UiSnapshot): Boolean {
        // A model's coordinates may be seconds old. Never replay a tap against a changed screen.
        val current = captureUiSnapshot()
        if (snapshot.packageName.isBlank() || current.windowId != snapshot.windowId ||
            current.packageName != snapshot.packageName || current.nodes != snapshot.nodes ||
            current.screenWidth != snapshot.screenWidth || current.screenHeight != snapshot.screenHeight
        ) return false
        currentCoroutineContext().ensureActive()
        val (w, h) = screenSize()
        val x = (normX.coerceIn(0, 1000) / 1000f) * w
        val y = (normY.coerceIn(0, 1000) / 1000f) * h
        return executeTap(x, y)
    }

    suspend fun executeTapNode(nodeId: Int, snapshot: UiSnapshot): Boolean {
        val target = snapshot.findNodeById(nodeId) ?: return false
        val bounds = RectF(
            target.boundsLeft.toFloat(),
            target.boundsTop.toFloat(),
            target.boundsRight.toFloat(),
            target.boundsBottom.toFloat(),
        )
        var live = AccessibilityTreeExtractor.findMatchingLiveNode(rootInActiveWindow, target, snapshot)
            ?: return false
        currentCoroutineContext().ensureActive()
        if (!target.clickable) return executeTap(target.centerX(), target.centerY(), bounds)
        while (!live.isClickable) live = live.parent ?: return false
        if (!live.isEnabled || live.isPassword || live.packageName?.toString() != snapshot.packageName) return false
        currentCoroutineContext().ensureActive()
        val clicked = live.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        if (clicked) actionOverlay?.showTap(target.centerX(), target.centerY(), bounds)
        return clicked
    }

    fun showHighlightNode(nodeId: Int, snapshot: UiSnapshot, style: PointStyle = PointStyle.AUTO): Boolean {
        val target = snapshot.findNodeById(nodeId) ?: return false
        val root = rootInActiveWindow ?: return false
        if (root.windowId != snapshot.windowId || root.packageName?.toString() != snapshot.packageName) return false
        val bounds = RectF(
            target.boundsLeft.toFloat(),
            target.boundsTop.toFloat(),
            target.boundsRight.toFloat(),
            target.boundsBottom.toFloat(),
        )
        val underline = style == PointStyle.UNDERLINE || (style == PointStyle.AUTO &&
            target.text.isNotBlank() && bounds.width() > bounds.height() * 2 && bounds.height() < resources.displayMetrics.density * 48)
        actionOverlay?.showHighlight(target.centerX(), target.centerY(), bounds, underline) ?: return false
        return true
    }

    fun showHighlightNormalized(normX: Int, normY: Int): Boolean {
        val (w, h) = screenSize()
        val x = (normX.coerceIn(0, 1000) / 1000f) * w
        val y = (normY.coerceIn(0, 1000) / 1000f) * h
        actionOverlay?.showHighlight(x, y, null)
        return true
    }

    fun showBlockedFeedback(nodeId: Int?, normX: Int?, normY: Int?, snapshot: UiSnapshot) {
        val (w, h) = screenSize()
        val target = nodeId?.let { snapshot.findNodeById(it) }
        if (target != null) {
            val bounds = RectF(
                target.boundsLeft.toFloat(),
                target.boundsTop.toFloat(),
                target.boundsRight.toFloat(),
                target.boundsBottom.toFloat(),
            )
            actionOverlay?.showBlocked(bounds, target.centerX(), target.centerY())
        } else if (normX != null && normY != null) {
            val x = (normX.coerceIn(0, 1000) / 1000f) * w
            val y = (normY.coerceIn(0, 1000) / 1000f) * h
            actionOverlay?.showBlocked(null, x, y)
        } else {
            actionOverlay?.showBlocked(null, w * 0.5f, h * 0.5f)
        }
    }

    suspend fun executeTypeText(
        text: String,
        nodeId: Int?,
        snapshot: UiSnapshot,
        submit: Boolean,
    ): Boolean {
        val target = if (nodeId == null) snapshot.nodes.singleOrNull { it.editable && it.enabled }
            else snapshot.findNodeById(nodeId)
        if (target == null) return false
        var live = AccessibilityTreeExtractor.findMatchingLiveNode(rootInActiveWindow, target, snapshot)
            ?: return false
        if (!live.isEditable) {
            // Only a known search affordance may expand into a different control.
            if (!target.isSearchField() || !executeTapNode(target.id, snapshot)) return false
            live = withTimeoutOrNull(650L) {
                var field: AccessibilityNodeInfo? = null
                while (field == null) {
                    delay(32L)
                    val root = rootInActiveWindow ?: continue
                    if (root.packageName?.toString() != snapshot.packageName) return@withTimeoutOrNull null
                    field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf {
                        it.isEditable && it.isEnabled && it.isVisibleToUser && !it.isPassword &&
                            it.packageName?.toString() == snapshot.packageName
                    }
                }
                field
            } ?: return false
        }

        currentCoroutineContext().ensureActive()
        live.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (!live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        if (!submit) return true
        // Never submit an old value after a rejected edit or a window change.
        repeat(12) {
            delay(40L)
            val root = rootInActiveWindow ?: return@repeat
            if (root.windowId != live.windowId || root.packageName?.toString() != snapshot.packageName) return false
            if (!live.refresh() || live.isPassword) return false
            if (live.isFocused && live.isEnabled && live.isVisibleToUser && live.text?.toString() == text) {
                currentCoroutineContext().ensureActive()
                return live.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }
        return false
    }

    suspend fun executeScroll(action: AgentAction.Scroll, viewer: UiSnapshot? = null): Boolean {
        val screen = viewer ?: if (action.advanceList) captureUiSnapshot() else null
        val list = if (viewer != null) Gallery.pager(viewer) ?: return false else screen?.moreResultsTarget()
        val (width, height) = screenSize()
        val w = list?.width() ?: width
        val h = list?.height() ?: height
        val direction = if (action.advanceList && list?.horizontalScroll == true) ScrollDirection.RIGHT else action.direction
        val (x1, y1, x2, y2) = when (direction) {
            ScrollDirection.DOWN -> listOf(w * 0.5f, h * 0.75f, w * 0.5f, h * 0.25f)
            ScrollDirection.UP -> listOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f)
            ScrollDirection.RIGHT -> listOf(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f)
            ScrollDirection.LEFT -> listOf(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f)
        }
        val sx = x1 + (list?.boundsLeft ?: 0)
        val sy = y1 + (list?.boundsTop ?: 0)
        val ex = x2 + (list?.boundsLeft ?: 0)
        val ey = y2 + (list?.boundsTop ?: 0)
        currentCoroutineContext().ensureActive()
        if (list != null) {
            val live = AccessibilityTreeExtractor.findMatchingLiveNode(rootInActiveWindow, list, screen ?: return false)
                ?: return false
            val move = if (direction == ScrollDirection.LEFT || direction == ScrollDirection.UP)
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            if (live.performAction(move)) {
                actionOverlay?.showSwipe(sx, sy, ex, ey)
                return true
            }
        }
        actionOverlay?.showSwipe(sx, sy, ex, ey)
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
        return dispatchGestureSuspend(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun executeGlobalNavigation(target: NavigateTarget): Boolean {
        val action = when (target) {
            NavigateTarget.HOME -> GLOBAL_ACTION_HOME
            NavigateTarget.BACK -> GLOBAL_ACTION_BACK
            NavigateTarget.RECENTS -> GLOBAL_ACTION_RECENTS
            NavigateTarget.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            NavigateTarget.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
        }
        return performGlobalAction(action)
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    companion object {
        private val instanceRef = AtomicReference<CueAccessibilityService?>(null)
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun getInstance(): CueAccessibilityService? = instanceRef.get()
    }
}
