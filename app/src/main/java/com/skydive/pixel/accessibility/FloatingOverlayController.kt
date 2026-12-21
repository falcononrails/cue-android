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
 * Top-center Dynamic-Island-style floating pill matching Paolo's Z Fold demo and
 * Pixel Material You colors. Shows crisp live status + last action timing
 * (e.g. "Opened Photos" / "instant · 28 ms").
 */
class FloatingOverlayController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onMicTap: () -> Unit,
    private val onStopTap: () -> Unit,
    private val onDismissAnswer: () -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: LinearLayout? = null
    private var pillContainer: LinearLayout? = null
    private var answerCard: LinearLayout? = null
    private var answerQuestionView: TextView? = null
    private var answerBodyView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var statusDot: View? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var stopButton: TextView? = null
    private var progressBar: ProgressBar? = null

    private var isVisible = false

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        handler.post {
            if (rootView != null) {
                rootView?.visibility = View.VISIBLE
                isVisible = true
                return@post
            }

            val wrapper = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = roundedBg(pillBgColor(), strokeColor(accentColor()), 28f)
                elevation = dp(10).toFloat()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            }
            pillContainer = container

            val mainRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                    marginEnd = dp(10)
                }
                background = circleBg(accentColor())
            }
            statusDot = dot

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }

            val title = TextView(context).apply {
                text = "Skydive"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            titleView = title

            val subtitle = TextView(context).apply {
                setTextColor(Color.parseColor("#B8C0CC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                visibility = View.GONE
            }
            subtitleView = subtitle

            textCol.addView(title)
            textCol.addView(subtitle)

            val stopBtn = TextView(context).apply {
                text = "Stop"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = roundedBg(Color.parseColor("#DC2626"), Color.parseColor("#F87171"), 16f)
                visibility = View.GONE
                setOnClickListener { onStopTap() }
            }
            stopButton = stopBtn

            mainRow.addView(dot)
            mainRow.addView(textCol)
            mainRow.addView(stopBtn)
            container.addView(mainRow)

            val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = 100
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(4),
                ).apply { topMargin = dp(6) }
            }
            progressBar = progress
            container.addView(progress)
            wrapper.addView(container)

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = roundedBg(pillBgColor(), strokeColor(accentColor()), 22f)
                elevation = dp(10).toFloat()
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(8)
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                setOnClickListener { onDismissAnswer() }
            }
            val qView = TextView(context).apply {
                setTextColor(Color.parseColor("#B8C0CC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                visibility = View.GONE
            }
            val bodyView = TextView(context).apply {
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                maxLines = 5
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(2) }
            }
            card.addView(qView)
            card.addView(bodyView)
            answerCard = card
            answerQuestionView = qView
            answerBodyView = bodyView
            wrapper.addView(card)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = 0
                y = dp(10)
            }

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
                            params.x = startX + dx.toInt()
                            params.y = (startY + dy.toInt()).coerceAtLeast(dp(6))
                            try {
                                windowManager.updateViewLayout(wrapper, params)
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
                windowManager.addView(wrapper, params)
                rootView = wrapper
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
            val wrapper = rootView ?: return@post
            val container = pillContainer ?: return@post
            val params = layoutParams ?: return@post

            val accent = accentColor()
            val liveRed = Color.parseColor("#EF4444")
            val amber = Color.parseColor("#F59E0B")

            val showStop = state.listeningSessionActive ||
                state.status == AgentStatus.COUNTDOWN ||
                state.status == AgentStatus.THINKING_NPU ||
                state.status == AgentStatus.FAST_PATH

            val (dotColor, title, subtitle) = when (state.status) {
                AgentStatus.LISTENING -> {
                    val sub = state.lastActionTitle.ifBlank { "" }.let { last ->
                        if (last.isNotBlank() && state.lastActionMeta.isNotBlank()) {
                            "$last · ${state.lastActionMeta}"
                        } else {
                            ""
                        }
                    }
                    Triple(liveRed, "Live", sub)
                }
                AgentStatus.TRANSCRIBING -> Triple(accent, "Hearing…", "")
                AgentStatus.FAST_PATH -> Triple(accent, state.transcript.ifBlank { "Acting" }, "instant")
                AgentStatus.THINKING_NPU -> Triple(accent, "Thinking…", state.transcript)
                AgentStatus.COUNTDOWN -> {
                    val secs = String.format(Locale.US, "%.1fs", state.countdownRemainingMs / 1000f)
                    Triple(amber, "Confirm in $secs", state.pendingSendLabel)
                }
                AgentStatus.SPEAKING -> Triple(accent, "Speaking", state.activeAnswer)
                AgentStatus.BLOCKED -> Triple(liveRed, "Payment blocked", state.statusMessage)
                AgentStatus.ERROR -> Triple(liveRed, "Notice", state.lastError.ifBlank { state.statusMessage })
                AgentStatus.IDLE -> {
                    if (state.lastActionTitle.isNotBlank()) {
                        Triple(accent, state.lastActionTitle, state.lastActionMeta)
                    } else {
                        Triple(accent, "Skydive", "")
                    }
                }
            }

            statusDot?.background = circleBg(dotColor)
            container.background = roundedBg(pillBgColor(), strokeColor(dotColor), 28f)
            titleView?.text = title
            subtitleView?.text = subtitle
            subtitleView?.visibility = if (subtitle.isNotBlank()) View.VISIBLE else View.GONE
            stopButton?.visibility = if (showStop) View.VISIBLE else View.GONE

            if (state.status == AgentStatus.COUNTDOWN && state.countdownTotalMs > 0) {
                progressBar?.visibility = View.VISIBLE
                val pct = ((state.countdownRemainingMs.toFloat() / state.countdownTotalMs.toFloat()) * 100).toInt()
                progressBar?.progress = pct.coerceIn(0, 100)
            } else {
                progressBar?.visibility = View.GONE
            }

            val showAnswerCard = state.activeAnswer.isNotBlank() || state.status == AgentStatus.BLOCKED
            val cardStroke = if (state.status == AgentStatus.BLOCKED) liveRed else accent
            answerCard?.apply {
                if (showAnswerCard) {
                    background = roundedBg(pillBgColor(), strokeColor(cardStroke), 22f)
                    val qText = state.transcript.trim()
                    answerQuestionView?.text = qText
                    answerQuestionView?.visibility = if (qText.isNotBlank()) View.VISIBLE else View.GONE
                    answerBodyView?.text = state.activeAnswer.ifBlank { state.statusMessage }
                    visibility = View.VISIBLE
                } else {
                    visibility = View.GONE
                }
            }

            val maxPillWidth = (context.resources.displayMetrics.widthPixels * 0.78f).toInt()
            val maxCardWidth = (context.resources.displayMetrics.widthPixels * 0.86f).toInt()
            val desiredWidth = when {
                showAnswerCard -> maxCardWidth
                subtitle.length > 28 -> maxPillWidth
                else -> WindowManager.LayoutParams.WRAP_CONTENT
            }
            if (params.width != desiredWidth) {
                params.width = desiredWidth
                try {
                    windowManager.updateViewLayout(wrapper, params)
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
            pillContainer = null
            answerCard = null
            answerQuestionView = null
            answerBodyView = null
            layoutParams = null
            isVisible = false
        }
    }

    private fun pillBgColor(): Int = Color.argb(238, 12, 14, 18)

    private fun strokeColor(color: Int): Int =
        Color.argb(120, Color.red(color), Color.green(color), Color.blue(color))

    private fun accentColor(): Int = try {
        context.getColor(android.R.color.system_accent1_200)
    } catch (_: Exception) {
        Color.parseColor("#A8C7FA")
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
}
