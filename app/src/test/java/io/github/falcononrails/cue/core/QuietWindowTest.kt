package io.github.falcononrails.cue.core

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietWindowTest {
    @Test
    fun `late speech cancels and releases listener before returning`() = runTest {
        var released = false
        val allowed = awaitQuietWindow(2500, { ready, speech ->
            try {
                ready()
                delay(2540)
                speech()
                awaitCancellation()
            } finally {
                released = true
            }
        }, {})
        assertFalse(allowed)
        assertTrue(released)
    }

    @Test
    fun `missing or disconnected microphone cannot approve an action`() = runTest {
        assertFalse(awaitQuietWindow(2500, { _, _ -> awaitCancellation() }, {}))
        assertFalse(awaitQuietWindow(2500, { ready, _ -> ready(); delay(800) }, {}))
    }

    @Test
    fun `quiet countdown starts only once the mic is ready`() = runTest {
        var listening = false
        assertTrue(awaitQuietWindow(2500, { ready, _ ->
            delay(600)
            listening = true
            ready()
            awaitCancellation()
        }, { assertTrue(listening) }))
    }
}
