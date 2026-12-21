package com.skydive.pixel.accessibility

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.skydive.pixel.core.AgentUiState
import kotlin.math.abs

/**
 * Translucent frosted mic tab docked on the right screen edge.
 * Vertically draggable; single tap toggles continuous live listening.
 */
class EdgeMicHandle(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onMicTap: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: FrameLayout? = null
    private var iconView: MicGlyphView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isVisible = false
    private var isLive = false

    @SuppressLint("ClickableViewAccessibility")
    fun attach() {
        handler.post {
            if (rootView != null) {
                rootView?.visibility = if (isVisible) View.VISIBLE else View.GONE
                return@post
            }

            val container = FrameLayout(context).apply {
                background = edgePillBg(idleFillColor(), strokeColor(accentColor()))
                elevation = dp(8f)
                visibility = if (isVisible) View.VISIBLE else View.GONE
            }

            val glyph = MicGlyphView(context, accentColor())
            val iconSize = dp(20f).toInt()
            container.addView(
                glyph,
                FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER).apply {
                    marginStart = dp(2f).toInt()
                },
            )
            iconView = glyph

            val params = WindowManager.LayoutParams(
                dp(36f).toInt(),
                dp(58f).toInt(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                x = 0
                y = 0
            }

            var startY = 0
            var touchY = 0f
            var moved = false

            container.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startY = params.y
                        touchY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dy = event.rawY - touchY
                        if (abs(dy) > dp(6f)) {
                            moved = true
                            val maxOffset = (context.resources.displayMetrics.heightPixels * 0.38f).toInt()
                            params.y = (startY + dy.toInt()).coerceIn(-maxOffset, maxOffset)
                            try {
                                windowManager.updateViewLayout(container, params)
                            } catch (_: Exception) {
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) onMicTap()
                        true
                    }
                    else -> false
                }
            }

            try {
                windowManager.addView(container, params)
                rootView = container
                layoutParams = params
            } catch (_: Exception) {
            }
        }
    }

    fun setUserVisible(visible: Boolean) {
        isVisible = visible
        handler.post {
            if (visible && rootView == null) {
                attach()
            } else {
                rootView?.visibility = if (visible) View.VISIBLE else View.GONE
            }
        }
    }

    fun hideTemporarily(hidden: Boolean) {
        handler.post {
            rootView?.visibility = if (hidden) View.INVISIBLE else if (isVisible) View.VISIBLE else View.GONE
        }
    }

    fun render(state: AgentUiState) {
        handler.post {
            val container = rootView ?: return@post
            val live = state.listeningSessionActive
            if (live == isLive) return@post
            isLive = live
            val liveRed = Color.parseColor("#EF4444")
            val tint = if (live) liveRed else accentColor()
            val fill = if (live) Color.argb(232, 64, 18, 22) else idleFillColor()
            container.background = edgePillBg(fill, strokeColor(tint))
            iconView?.setMode(live = live, color = tint)
        }
    }

    fun remove() {
        handler.post {
            rootView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            rootView = null
            iconView = null
            layoutParams = null
            isVisible = false
        }
    }

    private fun idleFillColor(): Int = Color.argb(190, 18, 21, 28)

    private fun strokeColor(color: Int): Int =
        Color.argb(130, Color.red(color), Color.green(color), Color.blue(color))

    private fun accentColor(): Int = try {
        context.getColor(android.R.color.system_accent1_200)
    } catch (_: Exception) {
        Color.parseColor("#A8C7FA")
    }

    private fun dp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics)

    private fun edgePillBg(fill: Int, stroke: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        val r = dp(20f)
        cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        setColor(fill)
        setStroke(dp(1f).toInt(), stroke)
    }

    private class MicGlyphView(context: Context, initialColor: Int) : View(context) {
        private var live = false
        private var glyphColor = initialColor

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = initialColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            color = initialColor
        }

        fun setMode(live: Boolean, color: Int) {
            this.live = live
            this.glyphColor = color
            fillPaint.color = color
            strokePaint.color = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val cx = w * 0.5f

            if (live) {
                val side = w * 0.44f
                val left = cx - side * 0.5f
                val top = h * 0.5f - side * 0.5f
                canvas.drawRoundRect(
                    RectF(left, top, left + side, top + side),
                    w * 0.1f,
                    w * 0.1f,
                    fillPaint,
                )
                return
            }

            // Crisp capsule mic icon
            strokePaint.strokeWidth = w * 0.09f
            val capW = w * 0.28f
            val capTop = h * 0.14f
            val capBottom = h * 0.56f
            canvas.drawRoundRect(
                RectF(cx - capW * 0.5f, capTop, cx + capW * 0.5f, capBottom),
                capW * 0.5f,
                capW * 0.5f,
                fillPaint,
            )

            val arcR = w * 0.27f
            val arcCenterY = h * 0.43f
            canvas.drawArc(
                RectF(cx - arcR, arcCenterY - arcR, cx + arcR, arcCenterY + arcR),
                0f,
                180f,
                false,
                strokePaint,
            )

            val stemTop = arcCenterY + arcR
            val stemBottom = h * 0.84f
            canvas.drawLine(cx, stemTop, cx, stemBottom, strokePaint)
            canvas.drawLine(cx - w * 0.18f, stemBottom, cx + w * 0.18f, stemBottom, strokePaint)
        }
    }
}
