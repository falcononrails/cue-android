package com.skydive.pixel.ai

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceFeedbackEngine(context: Context) {

    @Volatile
    private var ready = false

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            ready = true
        }
    }

    fun speak(text: String) {
        if (!ready || text.isBlank()) return
        try {
            tts.language = Locale.getDefault()
            tts.speak(text.take(400), TextToSpeech.QUEUE_FLUSH, null, "skydive_${System.nanoTime()}")
        } catch (_: Exception) {
        }
    }

    fun stop() {
        try {
            tts.stop()
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        try {
            tts.stop()
            tts.shutdown()
        } catch (_: Exception) {
        }
    }
}
