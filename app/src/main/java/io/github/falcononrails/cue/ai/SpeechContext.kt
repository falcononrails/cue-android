package io.github.falcononrails.cue.ai

/** Keep the edges of short utterances that can fall outside Silero's voiced segment. */
internal class SpeechContext(private val rate: Int) {
    private val recent = FloatArray(2 * rate)
    private var end = 0

    fun append(frame: FloatArray) {
        val offset = end % recent.size
        val first = minOf(frame.size, recent.size - offset)
        frame.copyInto(recent, offset, 0, first)
        if (first < frame.size) frame.copyInto(recent, 0, first)
        end += frame.size
    }

    fun includeEdges(start: Long, speech: FloatArray): FloatArray {
        if (speech.size > rate || start < maxOf(0, end - recent.size) || start + speech.size > end) return speech
        val from = maxOf(0, end - recent.size, start.toInt() - rate / 4)
        val until = minOf(end, start.toInt() + speech.size + rate / 10)
        val result = FloatArray(until - from)
        val offset = from % recent.size
        val first = minOf(result.size, recent.size - offset)
        recent.copyInto(result, 0, offset, offset + first)
        if (first < result.size) recent.copyInto(result, first, 0, result.size - first)
        return result
    }
}
