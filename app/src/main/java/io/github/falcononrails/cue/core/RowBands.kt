package io.github.falcononrails.cue.core

import kotlin.math.abs

/**
 * Locate repeated two-line rows without recognizing any text. Used for pointing
 * only when a chooser opened by Cue provides no accessible items.
 */
internal object RowBands {
    fun centers(width: Int, height: Int, pixels: IntArray): List<Int> {
        if (width < 100 || height < 100 || pixels.size != width * height) return emptyList()
        // Project horizontal changes in contrast onto the y axis, ignoring icons
        // in the margins. A line of text has many more edges than a divider.
        val lines = mutableListOf<IntRange>()
        val left = width / 6
        val right = width * 9 / 10
        val tolerance = maxOf(2, width / 270)
        var start = -1
        var end = -1
        for (y in 0 until height) {
            var edges = 0
            val offset = y * width
            var previous = pixels[offset + left] shr 8 and 255
            for (x in left + 1 until right) {
                val value = pixels[offset + x] shr 8 and 255
                if (abs(value - previous) > 24 && ++edges >= 8) break
                previous = value
            }
            if (edges >= 8) {
                if (start < 0) start = y
                end = y
            } else if (start >= 0 && y - end > tolerance) {
                if (end - start >= tolerance * 2) lines.add(start..end)
                start = -1
            }
        }
        // Require a continuous run of paired lines, with more space between
        // rows than within a row. Don't skip a missing row or guess across gaps.
        for (i in 0..lines.size - 6) {
            val pitch = lines[i + 2].first - lines[i].first
            val inside = lines[i + 1].first - lines[i].first
            if (pitch !in width / 16..width / 3 || inside !in pitch / 5..pitch * 45 / 100) continue
            val centers = mutableListOf<Int>()
            for (j in i until lines.lastIndex step 2) {
                val top = lines[j]
                val bottom = lines[j + 1]
                if (abs(top.first - lines[i].first - centers.size * pitch) > pitch / 8 ||
                    abs(bottom.first - top.first - inside) > pitch / 8 ||
                    bottom.last - top.first > pitch * 3 / 4) break
                centers.add((top.first + bottom.last) / 2)
            }
            if (centers.size >= 3) return centers
        }
        return emptyList()
    }
}
