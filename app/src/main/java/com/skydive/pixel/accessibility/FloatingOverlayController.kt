package com.skydive.pixel.accessibility

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.skydive.pixel.core.AgentStatus
import com.skydive.pixel.core.AgentUiState
import java.util.Locale
import kotlin.math.abs

/**
 * Compact floating orb / status pill rendered with TYPE_ACCESSIBILITY_OVERLAY so it stays
 * above any app without needing SYSTEM_ALERT_WINDOW permission.
 *
 * Automatically hides briefly during screenshots so the vision model sees the clean screen.
 */
class FloatingOverlayController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onMicTap: () -> Unit,
    private val onStopTap: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var statusDot: View? = null
    private var titleView: TextView? = null
    private var detailView: TextView? = null
    private var stopButton: TextView? = null
    private var progressBar: ProgressBar? = null

    private var isVisible = false
    private var isExpanded = false

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        handler.post {
            if (rootView != null) {
                rootView?.visibility = View.VISIBLE
                isVisible = true
                return@post
            }

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundedBg(Color.argb(235, 13, 19, 30), Color.argb(180, 34, 211, 238), 22f)
                elevation = dp(8).toFloat()
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                    marginEnd = dp(8)
                }
                background = circleBg(Color.parseColor("#22D3EE"))
            }
            statusDot = dot

            val title = TextView(context).apply {
                text = "Skydive"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            titleView = title

            val stopBtn = TextView(context).apply {
                text = "STOP"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = roundedBg(Color.parseColor("#DC2626"), Color.parseColor("#F87171"), 12f)
                visibility = View.GONE
                setOnClickListener { onStopTap() }
            }
            stopButton = stopBtn

            topRow.addView(dot)
            topRow.addView(title)
            topRow.addView(stopBtn)
            container.addView(topRow)

            val detail = TextView(context).apply {
                setTextColor(Color.parseColor("#CBD5E1"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                visibility = View.GONE
                setPadding(0, dp(4), 0, 0)
            }
            detailView = detail
            container.addView(detail)

            val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = 100
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(5),
                ).apply { topMargin = dp(6) }
            }
            progressBar = progress
            container.addView(progress)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(16)
                y = dp(140)
            }

            // Drag to reposition, short tap to trigger mic
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            var moved = false

            container.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - touchX
                        val dy = event.rawY - touchY
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                            moved = true
                            params.x = (startX - dx.toInt()).coerceAtLeast(0)
                            params.y = (startY + dy.toInt()).coerceAtLeast(dp(40))
                            try {
                                windowManager.updateViewLayout(container, params)
                            } catch (_: Exception) {
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) {
                            onMicTap()
                        }
                        true
                    }
                    else -> false
                }
            }

            try {
                windowManager.addView(container, params)
                rootView = container
                layoutParams = params
                isVisible = true
            } catch (_: Exception) {
            }
        }
    }

    fun hideTemporarily(hidden: Boolean) {
        handler.post {
            rootView?.visibility = if (hidden) View.INVISIBLE else if (isVisible) View.VISIBLE else View.GONE
        }
    }

    fun setUserVisible(visible: Boolean) {
        isVisible = visible
        handler.post {
            if (visible && rootView == null) {
                show()
            } else {
                rootView?.visibility = if (visible) View.VISIBLE else View.GONE
            }
        }
    }

    fun render(state: AgentUiState) {
        handler.post {
            val container = rootView as? LinearLayout ?: return@post
            val params = layoutParams ?: return@post

            val (dotColor, borderColor, titleText, showStop) = when (state.status) {
                AgentStatus.IDLE -> Quad("#22D3EE", "#22D3EE", "Skydive", false)
                AgentStatus.LISTENING -> Quad("#EF4444", "#F87171", "Listening…", true)
                AgentStatus.TRANSCRIBING -> Quad("#38BDF8", "#38BDF8", "Transcribing…", true)
                AgentStatus.FAST_PATH -> Quad("#34D399", "#34D399", "Fast path", true)
                AgentStatus.THINKING_NPU -> Quad("#A78BFA", "#A78BFA", "Tensor G6 NPU…", true)
                AgentStatus.COUNTDOWN -> {
                    val secs = String.format(Locale.US, "%.1fs", state.countdownRemainingMs / 1000f)
                    Quad("#F59E0B", "#FBBF24", "Send in $secs", true)
                }
                AgentStatus.SPEAKING -> Quad("#34D399", "#34D399", "Speaking", true)
                AgentStatus.BLOCKED -> Quad("#EF4444", "#EF4444", "Payment blocked", false)
                AgentStatus.ERROR -> Quad("#F87171", "#F87171", "Error", false)
            }

            statusDot?.background = circleBg(Color.parseColor(dotColor))
            container.background = roundedBg(Color.argb(238, 13, 19, 30), Color.parseColor(borderColor), 22f)
            titleView?.text = titleText
            stopButton?.visibility = if (showStop) View.VISIBLE else View.GONE

            val detailText = when {
                state.status == AgentStatus.COUNTDOWN ->
                    "About to tap \"${state.pendingSendLabel}\" — say STOP"
                state.status == AgentStatus.BLOCKED -> state.statusMessage
                state.activeAnswer.isNotBlank() && state.status != AgentStatus.IDLE -> state.activeAnswer
                state.transcript.isNotBlank() && state.status != AgentStatus.IDLE -> state.transcript
                state.status == AgentStatus.ERROR -> state.lastError.ifBlank { state.statusMessage }
                else -> ""
            }

            val shouldExpand = detailText.isNotBlank()
            detailView?.text = detailText
            detailView?.visibility = if (shouldExpand) View.VISIBLE else View.GONE

            if (state.status == AgentStatus.COUNTDOWN && state.countdownTotalMs > 0) {
                progressBar?.visibility = View.VISIBLE
                val pct = ((state.countdownRemainingMs.toFloat() / state.countdownTotalMs.toFloat()) * 100).toInt()
                progressBar?.progress = pct.coerceIn(0, 100)
            } else {
                progressBar?.visibility = View.GONE
            }

            val desiredWidth = if (shouldExpand) dp(260) else WindowManager.LayoutParams.WRAP_CONTENT
            if (isExpanded != shouldExpand || params.width != desiredWidth) {
                isExpanded = shouldExpand
                params.width = desiredWidth
                try {
                    windowManager.updateViewLayout(container, params)
                } catch (_: Exception) {
                }
            }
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
            layoutParams = null
            isVisible = false
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics,
        ).toInt()

    private fun roundedBg(fill: Int, stroke: Int, radiusDp: Float) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            radiusDp,
            context.resources.displayMetrics,
        )
        setColor(fill)
        setStroke(dp(1), stroke)
    }

    private fun circleBg(fill: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
    }

    private data class Quad(
        val dotColor: String,
        val borderColor: String,
        val title: String,
        val showStop: Boolean,
    )
}
