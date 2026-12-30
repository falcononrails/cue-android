package io.github.falcononrails.cue.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Start the countdown only once recording starts. Any speech or loss of the mic vetoes it. */
internal suspend fun awaitQuietWindow(
    durationMs: Long,
    listen: suspend (onReady: () -> Unit, onSpeech: () -> Unit) -> Unit,
    onTick: (Long) -> Unit,
): Boolean = coroutineScope {
    val ready = CompletableDeferred<Boolean>()
    val veto = CompletableDeferred<Unit>()
    val listener = launch {
        try {
            listen({ ready.complete(true) }, { veto.complete(Unit) })
        } finally {
            ready.complete(false)
            veto.complete(Unit)
        }
    }
    try {
        if (withTimeoutOrNull(3_000) { ready.await() } != true) return@coroutineScope false
        var remaining = durationMs
        while (remaining > 0) {
            onTick(remaining)
            val tick = minOf(remaining, 100L)
            if (withTimeoutOrNull(tick) { veto.await() } != null) return@coroutineScope false
            remaining -= tick
        }
        // Include the last few Silero frames even if speech starts just before zero.
        withTimeoutOrNull(192L) { veto.await() } == null
    } finally {
        listener.cancelAndJoin()
    }
}
