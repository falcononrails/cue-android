package com.skydive.pixel.accessibility

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.skydive.pixel.core.UiSnapshot
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Scales a screenshot and draws crisp Set-of-Mark (SoM) numbered badges over interactive
 * elements so Gemma 4 on Tensor G6 NPU can pick exact `tap_id` actions instead of guessing pixels.
 */
object SetOfMarkAnnotator {

    private const val MAX_LONG_EDGE_PX = 1200
    private const val JPEG_QUALITY = 82
    private const val MAX_BADGES = 60

    fun annotateToJpeg(
        source: Bitmap,
        snapshot: UiSnapshot,
        drawBadges: Boolean = true,
    ): ByteArray {
        val longEdge = max(source.width, source.height).coerceAtLeast(1)
        val scale = if (longEdge > MAX_LONG_EDGE_PX) {
            MAX_LONG_EDGE_PX.toFloat() / longEdge.toFloat()
        } else {
            1f
        }
        val targetW = (source.width * scale).toInt().coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)

        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        val mutable = if (scaled.isMutable && scaled.config == Bitmap.Config.ARGB_8888) {
            scaled
        } else {
            scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                if (scaled !== source) scaled.recycle()
            }
        }

        if (drawBadges && snapshot.nodes.isNotEmpty()) {
            val canvas = Canvas(mutable)
            val sx = targetW.toFloat() / snapshot.screenWidth.coerceAtLeast(1).toFloat()
            val sy = targetH.toFloat() / snapshot.screenHeight.coerceAtLeast(1).toFloat()

            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = Color.argb(180, 34, 211, 238) // cyan
            }
            val editBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = Color.argb(210, 52, 211, 153) // emerald
            }
            val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(225, 14, 21, 34)
            }
            val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (targetW * 0.028f).coerceIn(13f, 20f)
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }

            val interactive = snapshot.nodes
                .filter { it.clickable || it.editable }
                .take(MAX_BADGES)

            for (node in interactive) {
                val left = (node.boundsLeft * sx).coerceIn(0f, targetW.toFloat())
                val top = (node.boundsTop * sy).coerceIn(0f, targetH.toFloat())
                val right = (node.boundsRight * sx).coerceIn(0f, targetW.toFloat())
                val bottom = (node.boundsBottom * sy).coerceIn(0f, targetH.toFloat())
                if (right - left < 8f || bottom - top < 8f) continue

                canvas.drawRect(left, top, right, bottom, if (node.editable) editBoxPaint else boxPaint)

                val tag = node.id.toString()
                val textW = badgeTextPaint.measureText(tag)
                val badgeW = max(textW + 8f, badgeTextPaint.textSize + 4f)
                val badgeH = badgeTextPaint.textSize + 5f
                val bx = left.coerceIn(0f, (targetW - badgeW).coerceAtLeast(0f))
                val by = top.coerceIn(0f, (targetH - badgeH).coerceAtLeast(0f))
                val rect = RectF(bx, by, bx + badgeW, by + badgeH)
                canvas.drawRoundRect(rect, 5f, 5f, badgeBgPaint)
                canvas.drawText(
                    tag,
                    rect.centerX(),
                    rect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f,
                    badgeTextPaint,
                )
            }
        }

        val out = ByteArrayOutputStream()
        mutable.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        mutable.recycle()
        return out.toByteArray()
    }
}
