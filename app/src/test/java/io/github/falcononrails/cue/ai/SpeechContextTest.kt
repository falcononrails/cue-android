package io.github.falcononrails.cue.ai

import org.junit.Assert.*
import org.junit.Test

class SpeechContextTest {
    @Test fun leadingAndTrailingContextStayWithinTheRecording() {
        val audio = FloatArray(63) { it.toFloat() }
        val history = SpeechContext(20)
        history.append(audio.copyOfRange(0, 30))
        assertArrayEquals(audio.copyOfRange(0, 12), history.includeEdges(2, audio.copyOfRange(2, 10)), 0f)
        history.append(audio.copyOfRange(30, 50))
        history.append(audio.copyOfRange(50, 63))
        assertArrayEquals(audio.copyOfRange(32, 46), history.includeEdges(37, audio.copyOfRange(37, 44)), 0f)
        assertArrayEquals(audio.copyOfRange(50, 63), history.includeEdges(55, audio.copyOfRange(55, 62)), 0f)
        val old = audio.copyOfRange(1, 10)
        assertSame(old, history.includeEdges(1, old))
        val long = audio.copyOfRange(26, 57)
        assertSame(long, history.includeEdges(26, long))
    }
}
