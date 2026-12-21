package com.skydive.pixel.accessibility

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
import com.skydive.pixel.agent.AgentOrchestrator
import com.skydive.pixel.core.AgentUiState
import com.skydive.pixel.core.NavigateTarget
import com.skydive.pixel.core.ScrollDirection
import com.skydive.pixel.core.UiSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

class SkydiveAccessibilityService : AccessibilityService() {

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
        instanceRef.compareAndSet(this, null)
        _isConnected.value = false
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
        delay(45L)
        return try {
            suspendCancellableCoroutine { cont ->
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val buffer = screenshot.hardwareBuffer
                            val bitmap = try {
                                val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                hw?.copy(Bitmap.Config.ARGB_8888, false).also { hw?.recycle() }
                            } catch (_: Exception) {
                                null
                            } finally {
                                buffer.close()
                            }
                            if (cont.isActive) cont.resume(bitmap)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    },
                )
            }
        } finally {
            overlay?.hideTemporarily(false)
            edgeMicHandle?.hideTemporarily(false)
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

    suspend fun executeTapNormalized(normX: Int, normY: Int): Boolean {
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
        actionOverlay?.showTap(target.centerX(), target.centerY(), bounds)

        var live = AccessibilityTreeExtractor.findMatchingLiveNode(rootInActiveWindow, target)
        while (live != null && !live.isClickable) {
            live = live.parent
        }
        if (live != null && live.isClickable) {
            if (live.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        }
        return executeTap(target.centerX(), target.centerY(), bounds)
    }

    fun showHighlightNode(nodeId: Int, snapshot: UiSnapshot): Boolean {
        val target = snapshot.findNodeById(nodeId) ?: return false
        val bounds = RectF(
            target.boundsLeft.toFloat(),
            target.boundsTop.toFloat(),
            target.boundsRight.toFloat(),
            target.boundsBottom.toFloat(),
        )
        actionOverlay?.showCircle(target.centerX(), target.centerY(), bounds)
        return true
    }

    fun showHighlightNormalized(normX: Int, normY: Int): Boolean {
        val (w, h) = screenSize()
        val x = (normX.coerceIn(0, 1000) / 1000f) * w
        val y = (normY.coerceIn(0, 1000) / 1000f) * h
        actionOverlay?.showCircle(x, y, null)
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
        val targetNode = nodeId?.let { snapshot.findNodeById(it) }
            ?: snapshot.nodes.firstOrNull { it.editable }
        var live = targetNode?.let { AccessibilityTreeExtractor.findMatchingLiveNode(rootInActiveWindow, it) }

        if (live != null && !live.isEditable && targetNode != null) {
            // e.g., Search bar placeholder button -> click to expand, then find focused editable node
            executeTapNode(targetNode.id, snapshot)
            delay(280L)
            live = findFocusedEditable(rootInActiveWindow)
        } else if (live == null) {
            live = findFocusedEditable(rootInActiveWindow)
        }

        if (live == null) return false

        live.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (submit) {
            delay(150L)
            live.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return ok
    }

    suspend fun executeScroll(direction: ScrollDirection): Boolean {
        val (w, h) = screenSize()
        val (sx, sy, ex, ey) = when (direction) {
            ScrollDirection.DOWN -> listOf(w * 0.5f, h * 0.75f, w * 0.5f, h * 0.25f)
            ScrollDirection.UP -> listOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.78f)
            ScrollDirection.RIGHT -> listOf(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f)
            ScrollDirection.LEFT -> listOf(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f)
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

    private fun findFocusedEditable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable && root.isVisibleToUser && root.isFocused) return root
        var fallback: AccessibilityNodeInfo? = null
        if (root.isEditable && root.isVisibleToUser) fallback = root
        for (i in 0 until root.childCount) {
            val child = try {
                root.getChild(i)
            } catch (_: Exception) {
                null
            }
            val found = findFocusedEditable(child)
            if (found != null) {
                if (found.isFocused) return found
                if (fallback == null) fallback = found
            }
        }
        return fallback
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
        private val instanceRef = AtomicReference<SkydiveAccessibilityService?>(null)
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun getInstance(): SkydiveAccessibilityService? = instanceRef.get()
    }
}
