package io.github.falcononrails.cue.accessibility

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator

/**
 * Full-screen pass-through overlay that draws smooth visual feedback (tap ripples, target
 * bounding-box highlights, swipe trails, and blocked payment markers) while Cue acts.
 *
 * Uses TYPE_ACCESSIBILITY_OVERLAY + FLAG_NOT_TOUCHABLE so it needs zero extra permissions,
 * never intercepts touches, and stays View.GONE when idle.
 */
class ScreenActionOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var canvasView: ActionCanvasView? = null
    private var animator: ValueAnimator? = null

    fun attach() {
        handler.post {
            if (canvasView != null) return@post
            val view = ActionCanvasView(context).apply {
                visibility = View.GONE
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                // Targets are in full display coordinates, including the cutout and bars.
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            }
            try {
                windowManager.addView(view, params)
                canvasView = view
            } catch (_: Exception) {
            }
        }
    }

    fun showTap(x: Float, y: Float, bounds: RectF? = null) {
        handler.post {
            val view = canvasView ?: return@post
            val (fromX, fromY) = view.lastCursorPosition()
            startAnim(view, Effect.Tap(fromX, fromY, x, y, bounds), durationMs = 460L)
            view.updateCursorPosition(x, y)
        }
    }

    fun showHighlight(x: Float, y: Float, bounds: RectF? = null, underline: Boolean = false) {
        handler.post {
            val view = canvasView ?: return@post
            val (fromX, fromY) = view.lastCursorPosition()
            startAnim(view, Effect.Highlight(fromX, fromY, x, y, bounds, underline), durationMs = 3200L)
            view.updateCursorPosition(x, y)
        }
    }

    fun showSwipe(startX: Float, startY: Float, endX: Float, endY: Float) {
        handler.post {
            val view = canvasView ?: return@post
            startAnim(view, Effect.Swipe(startX, startY, endX, endY), durationMs = 480L)
            view.updateCursorPosition(endX, endY)
        }
    }

    fun showBlocked(bounds: RectF?, x: Float, y: Float) {
        handler.post {
            val view = canvasView ?: return@post
            startAnim(view, Effect.Blocked(bounds, x, y), durationMs = 650L)
        }
    }

    fun clearImmediately() {
        handler.post {
            animator?.cancel()
            animator = null
            canvasView?.apply {
                clear()
                visibility = View.GONE
            }
        }
    }

    fun remove() {
        handler.post {
            animator?.cancel()
            animator = null
            canvasView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            canvasView = null
        }
    }

    private fun startAnim(view: ActionCanvasView, effect: Effect, durationMs: Long) {
        // cancel() also calls the old end listener, which clears the previous effect.
        animator?.cancel()
        view.setEffect(effect)
        view.visibility = View.VISIBLE
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                view.progress = anim.animatedValue as Float
                view.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.clear()
                    view.visibility = View.GONE
                }
            })
            start()
        }
    }

    private sealed class Effect {
        data class Tap(
            val fromX: Float,
            val fromY: Float,
            val x: Float,
            val y: Float,
            val bounds: RectF?,
        ) : Effect()
        data class Highlight(
            val fromX: Float,
            val fromY: Float,
            val x: Float,
            val y: Float,
            val bounds: RectF?,
            val underline: Boolean,
        ) : Effect()
        data class Swipe(val sx: Float, val sy: Float, val ex: Float, val ey: Float) : Effect()
        data class Blocked(val bounds: RectF?, val x: Float, val y: Float) : Effect()
    }

    private class ActionCanvasView(context: Context) : View(context) {
        private val screenOrigin = IntArray(2)
        private val scratchBounds = RectF()
        private var effect: Effect? = null
        var progress: Float = 0f
        private var lastX: Float = -1f
        private var lastY: Float = -1f

        fun lastCursorPosition(): Pair<Float, Float> {
            val fallbackX = resources.displayMetrics.widthPixels * 0.5f
            val fallbackY = resources.displayMetrics.heightPixels * 0.5f
            return if (lastX >= 0f && lastY >= 0f) lastX to lastY else fallbackX to fallbackY
        }

        fun updateCursorPosition(x: Float, y: Float) {
            lastX = x
            lastY = y
        }

        private val accentColor: Int = try {
            context.getColor(android.R.color.system_accent1_200)
        } catch (_: Exception) {
            Color.parseColor("#A8C7FA")
        }
        private val blockedColor = Color.parseColor("#EF4444")

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(3.5f)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val boxStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2.5f)
        }
        private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(4.5f)
            strokeCap = Paint.Cap.ROUND
        }
        private val circleHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(7.5f)
            strokeCap = Paint.Cap.ROUND
        }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(6f)
            strokeCap = Paint.Cap.ROUND
        }

        fun setEffect(newEffect: Effect) {
            effect = newEffect
            progress = 0f
            invalidate()
        }

        fun clear() {
            effect = null
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val e = effect ?: return
            // Some window managers still inset overlays. Read the actual position after
            // layout, including after a rotation. All effects share the same transform.
            getLocationOnScreen(screenOrigin)
            val left = screenOrigin[0].toFloat()
            val top = screenOrigin[1].toFloat()
            val save = canvas.save()
            canvas.translate(-left, -top)
            drawEffect(canvas, e, left, top)
            canvas.restoreToCount(save)
        }

        private fun drawEffect(canvas: Canvas, e: Effect, screenX: Float, screenY: Float) {
            val fade = (1f - progress).coerceIn(0f, 1f)

            when (e) {
                is Effect.Tap -> {
                    val glideEnd = 0.35f
                    if (progress <= glideEnd) {
                        val t = (progress / glideEnd).coerceIn(0f, 1f)
                        val eased = 1f - (1f - t) * (1f - t)
                        val cx = e.fromX + (e.x - e.fromX) * eased
                        val cy = e.fromY + (e.y - e.fromY) * eased
                        fillPaint.color = withAlpha(accentColor, 72)
                        canvas.drawCircle(cx, cy, dp(16f), fillPaint)
                        fillPaint.color = withAlpha(accentColor, 245)
                        canvas.drawCircle(cx, cy, dp(7f), fillPaint)
                    } else {
                        val ringT = ((progress - glideEnd) / (1f - glideEnd)).coerceIn(0f, 1f)
                        val ringFade = (1f - ringT).coerceIn(0f, 1f)
                        if (e.bounds != null) {
                            val r = dp(14f)
                            fillPaint.color = withAlpha(accentColor, (ringFade * 52).toInt())
                            boxStrokePaint.color = withAlpha(accentColor, (ringFade * 210).toInt())
                            canvas.drawRoundRect(e.bounds, r, r, fillPaint)
                            canvas.drawRoundRect(e.bounds, r, r, boxStrokePaint)
                        }
                        val radius = dp(10f) + dp(40f) * ringT
                        ringPaint.color = withAlpha(accentColor, (ringFade * 235).toInt())
                        canvas.drawCircle(e.x, e.y, radius, ringPaint)

                        fillPaint.color = withAlpha(accentColor, (ringFade * 255).toInt())
                        canvas.drawCircle(e.x, e.y, dp(6f) * (1f - ringT * 0.4f), fillPaint)
                    }
                }

                is Effect.Highlight -> {
                    val glideEnd = 0.15f
                    val drawEnd = 0.40f
                    val holdEnd = 0.93f
                    if (progress <= glideEnd) {
                        val t = (progress / glideEnd).coerceIn(0f, 1f)
                        val eased = 1f - (1f - t) * (1f - t)
                        val cx = e.fromX + (e.x - e.fromX) * eased
                        val cy = e.fromY + (e.y - e.fromY) * eased
                        fillPaint.color = withAlpha(accentColor, 84)
                        canvas.drawCircle(cx, cy, dp(16f), fillPaint)
                        fillPaint.color = withAlpha(accentColor, 255)
                        canvas.drawCircle(cx, cy, dp(7f), fillPaint)
                    } else {
                        val sweepFraction = if (progress <= drawEnd) {
                            ((progress - glideEnd) / (drawEnd - glideEnd)).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        val alphaScale = if (progress <= holdEnd) {
                            1f
                        } else {
                            (1f - (progress - holdEnd) / (1f - holdEnd)).coerceIn(0f, 1f)
                        }
                        circleHaloPaint.color = withAlpha(Color.BLACK, (alphaScale * 172).toInt())
                        circlePaint.color = withAlpha(accentColor, (alphaScale * 245).toInt())
                        val inset = circleHaloPaint.strokeWidth / 2f
                        if (e.underline && e.bounds != null) {
                            val left = e.bounds.left.coerceAtLeast(screenX + inset)
                            val right = e.bounds.right.coerceAtMost(screenX + width - inset)
                            val y = e.bounds.bottom.coerceAtMost(screenY + height - inset)
                            if (left >= right || y < screenY + inset) return
                            val tip = left + (right - left) * sweepFraction
                            canvas.drawLine(left, y, tip, y, circleHaloPaint)
                            canvas.drawLine(left, y, tip, y, circlePaint)
                            return
                        }
                        val pad = dp(10f)
                        val minRadius = dp(38f)
                        val oval = scratchBounds
                        if (e.bounds != null) {
                            val halfW = (e.bounds.width() * 0.5f + pad).coerceAtLeast(minRadius)
                            val halfH = (e.bounds.height() * 0.5f + dp(5f)).coerceAtLeast(dp(18f))
                            val cx = e.bounds.centerX()
                            val cy = e.bounds.centerY()
                            oval.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
                        } else {
                            oval.set(e.x - minRadius, e.y - minRadius, e.x + minRadius, e.y + minRadius)
                        }
                        // Keep the full stroke visible around edge-to-edge rows and on white screens.
                        if (!oval.intersect(screenX + inset, screenY + inset,
                                screenX + width - inset, screenY + height - inset)) return
                        val sweepAngle = 360f * sweepFraction
                        canvas.drawArc(oval, -90f, sweepAngle, false, circleHaloPaint)
                        canvas.drawArc(oval, -90f, sweepAngle, false, circlePaint)
                    }
                }

                is Effect.Swipe -> {
                    val headX = e.sx + (e.ex - e.sx) * progress
                    val headY = e.sy + (e.ey - e.sy) * progress
                    trailPaint.color = withAlpha(accentColor, (fade * 190).toInt())
                    canvas.drawLine(e.sx, e.sy, headX, headY, trailPaint)

                    fillPaint.color = withAlpha(accentColor, (fade * 245).toInt())
                    canvas.drawCircle(headX, headY, dp(10f), fillPaint)
                    ringPaint.color = withAlpha(Color.WHITE, (fade * 180).toInt())
                    canvas.drawCircle(headX, headY, dp(16f), ringPaint)
                }

                is Effect.Blocked -> {
                    val r = dp(14f)
                    val targetBox = e.bounds ?: scratchBounds.apply {
                        set(e.x - dp(38f), e.y - dp(38f), e.x + dp(38f), e.y + dp(38f))
                    }
                    fillPaint.color = withAlpha(blockedColor, (fade * 70).toInt())
                    boxStrokePaint.color = withAlpha(blockedColor, (fade * 245).toInt())
                    canvas.drawRoundRect(targetBox, r, r, fillPaint)
                    canvas.drawRoundRect(targetBox, r, r, boxStrokePaint)

                    val cross = dp(14f)
                    ringPaint.color = withAlpha(blockedColor, (fade * 255).toInt())
                    canvas.drawLine(e.x - cross, e.y - cross, e.x + cross, e.y + cross, ringPaint)
                    canvas.drawLine(e.x + cross, e.y - cross, e.x - cross, e.y + cross, ringPaint)
                }
            }
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

        private fun dp(value: Float): Float =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
    }
}
