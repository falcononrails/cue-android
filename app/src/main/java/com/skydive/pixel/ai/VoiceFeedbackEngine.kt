package com.skydive.pixel.ai

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

class VoiceFeedbackEngine(context: Context) {

    @Volatile
    private var ready = false

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            ready = true
        }
    }

    /**
     * Speaks text and suspends until playback finishes (with a 12s safety cap) so continuous
     * listening does not reopen the microphone while Skydive is still talking.
     */
    suspend fun speakAndAwait(text: String) {
        if (!ready || text.isBlank()) return
        val utteranceId = "skydive_${System.nanoTime()}"
        withTimeoutOrNull(12_000L) {
            suspendCancellableCoroutine { cont ->
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        if (id == utteranceId && cont.isActive) cont.resume(Unit)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) {
                        if (id == utteranceId && cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(id: String?, errorCode: Int) {
                        if (id == utteranceId && cont.isActive) cont.resume(Unit)
                    }
                })
                cont.invokeOnCancellation { stop() }
                try {
                    tts.language = Locale.getDefault()
                    val res = tts.speak(text.take(400), TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                    if (res != TextToSpeech.SUCCESS && cont.isActive) {
                        cont.resume(Unit)
                    }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }
    }

    fun stop() {
        try {
            tts.stop()
        } catch (_: Exception) {
        }
    }
}
