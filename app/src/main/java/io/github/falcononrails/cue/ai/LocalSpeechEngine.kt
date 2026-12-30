package io.github.falcononrails.cue.ai

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SttResult(
    val text: String,
    val latencyMs: Long,
    val engineLabel: String,
)

/**
 * Dual-mode 100% local speech-to-text engine:
 * 1. Primary: sherpa-onnx v2.0.4 (Parakeet TDT 0.6B v3 int8 or Moonshine Tiny EN int8) + Silero VAD v5.
 * 2. Instant Fallback: Android on-device SpeechRecognizer only.
 */
class LocalSpeechEngine(private val context: Context) {

    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var cachedVad: Vad? = null
    private var cachedVadPath: String? = null
    private var loadedModelDir: String? = null
    private var loadedEngineLabel: String = "Android Offline STT"

    suspend fun ensureLoaded(preferredSttId: String): String = withContext(Dispatchers.IO) {
        mutex.withLock { ensureLoadedLocked(preferredSttId) }
    }

    private fun ensureLoadedLocked(preferredSttId: String): String {
        val spec = ModelCatalog.findAnyInstalledStt(context, preferredSttId)
        if (spec == null) {
            releaseSherpaLocked()
            loadedEngineLabel = "Android Offline STT"
            return loadedEngineLabel
        }
        val dir = ModelCatalog.targetPath(context, spec)
        if (recognizer != null && loadedModelDir == dir.absolutePath) {
            return loadedEngineLabel
        }
        releaseSherpaLocked()

        val config = buildSherpaConfig(dir)
        if (config == null) {
            loadedEngineLabel = "Android Offline STT"
            return loadedEngineLabel
        }
        try {
            recognizer = OfflineRecognizer(assetManager = null, config = config)
            loadedModelDir = dir.absolutePath
            loadedEngineLabel = if (spec.id == ModelCatalog.ID_PARAKEET_V3) {
                "Parakeet TDT v3"
            } else {
                "Moonshine Tiny EN"
            }
        } catch (_: Throwable) {
            recognizer = null
            loadedModelDir = null
            loadedEngineLabel = "Android Offline STT"
        }
        return loadedEngineLabel
    }

    // A native recognizer or VAD must not be reset or released during capture or decode.
    suspend fun listenOnce(
        preferredSttId: String,
        maxDurationMs: Long = 20_000L,
        onPartialState: (String) -> Unit = {},
        onReady: () -> Unit = {},
        onSpeech: () -> Unit = {},
    ): SttResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoadedLocked(preferredSttId)
            ensureActive()
            val activeRec = recognizer
            if (activeRec != null) {
                listenWithSherpa(activeRec, maxDurationMs, onPartialState, onReady, onSpeech)
            } else {
                listenWithAndroidOffline(onPartialState, onReady, onSpeech)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun listenWithSherpa(
        rec: OfflineRecognizer,
        maxDurationMs: Long,
        onPartialState: (String) -> Unit,
        onReady: () -> Unit,
        onSpeech: () -> Unit,
    ): SttResult {
        val sampleRate = 16000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val vadFile = ModelCatalog.find(ModelCatalog.ID_SILERO_VAD)
            ?.let { ModelCatalog.targetPath(context, it) }
            ?.takeIf { it.isFile }

        val vad = vadFile?.let { file ->
            if (cachedVad != null && cachedVadPath == file.absolutePath) {
                cachedVad!!.apply { reset() }
            } else {
                try {
                    cachedVad?.release()
                } catch (_: Exception) {
                }
                try {
                    Vad(
                        assetManager = null,
                        config = VadModelConfig(
                            sileroVadModelConfig = SileroVadModelConfig(
                                model = file.absolutePath,
                                threshold = 0.50f,
                                minSilenceDuration = 0.32f,
                                minSpeechDuration = 0.12f,
                                windowSize = 512,
                                maxSpeechDuration = 20f,
                            ),
                            sampleRate = sampleRate,
                            numThreads = 1,
                            provider = "cpu",
                        ),
                    ).also {
                        cachedVad = it
                        cachedVadPath = file.absolutePath
                    }
                } catch (_: Throwable) {
                    cachedVad = null
                    cachedVadPath = null
                    null
                }
            }
        }

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone unavailable" }
            onReady()
            val startMs = SystemClock.elapsedRealtime()
            val window = 512
            val shorts = ShortArray(window)
            val frame = FloatArray(window)
            val edges = if (vad != null) SpeechContext(sampleRate) else null
            val history = if (vad == null) ArrayDeque<FloatArray>(160) else null
            var speechStarted = false
            var silenceFrames = 0
            var filled = 0
            while (SystemClock.elapsedRealtime() - startMs < maxDurationMs) {
                currentCoroutineContext().ensureActive()
                val count = recorder.read(shorts, filled, window - filled)
                check(count > 0) { "Microphone read failed ($count)" }
                filled += count
                if (filled < window) continue
                filled = 0
                for (i in shorts.indices) frame[i] = shorts[i] / 32768f

                val speaking = if (vad != null) {
                    edges?.append(frame)
                    vad.acceptWaveform(frame)
                    if (!vad.empty()) break
                    vad.isSpeechDetected()
                } else {
                    checkNotNull(history)
                    if (history.size >= 160) history.removeFirst()
                    history.addLast(frame.copyOf())
                    var energy = 0f
                    for (sample in frame) energy += sample * sample
                    energy > 0.025f * 0.025f * window
                }
                if (speaking) {
                    if (!speechStarted) {
                        speechStarted = true
                        onSpeech()
                        onPartialState("Hearing speech…")
                    }
                    silenceFrames = 0
                } else if (vad == null && speechStarted && ++silenceFrames >= 10) {
                    break
                }
            }

            recorder.stop()
            currentCoroutineContext().ensureActive()
            val samples = if (vad != null) {
                if (vad.empty()) vad.flush()
                if (vad.empty()) null else {
                    val segment = vad.front()
                    vad.pop()
                    checkNotNull(edges).includeEdges(segment.start, segment.samples)
                }
            } else if (speechStarted && history != null) {
                FloatArray(history.size * window).also { all ->
                    history.forEachIndexed { index, chunk -> chunk.copyInto(all, index * window) }
                }
            } else null
            if (samples == null || samples.size < sampleRate / 5) {
                return SttResult("", 0L, loadedEngineLabel)
            }

            onPartialState("Transcribing…")
            val t0 = SystemClock.elapsedRealtime()
            val text = rec.transcribe(samples, sampleRate)
            val latencyMs = SystemClock.elapsedRealtime() - t0
            Log.i("Cue", "STT($loadedEngineLabel) decode=${latencyMs}ms")
            return SttResult(text, latencyMs, loadedEngineLabel)
        } finally {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
            } catch (_: Exception) {
            }
            recorder.release()
        }
    }

    private suspend fun listenWithAndroidOffline(
        onPartialState: (String) -> Unit,
        onReady: () -> Unit,
        onSpeech: () -> Unit,
    ): SttResult = withContext(Dispatchers.Main.immediate) {
        check(SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            "Offline speech unavailable. Download a speech model in Models."
        }
        val sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine { cont ->
                var tStart = SystemClock.elapsedRealtime()
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (!cont.isActive) return
                        onReady()
                        onPartialState("Listening…")
                    }

                    override fun onBeginningOfSpeech() {
                        if (!cont.isActive) return
                        onSpeech()
                        onPartialState("Hearing speech…")
                    }

                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}

                    override fun onEndOfSpeech() {
                        if (!cont.isActive) return
                        tStart = SystemClock.elapsedRealtime()
                        onPartialState("Transcribing…")
                    }

                    override fun onError(error: Int) {
                        if (!cont.isActive) return
                        if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) {
                            cont.resume(SttResult("", 0L, loadedEngineLabel))
                        } else {
                            cont.resumeWithException(IllegalStateException("On-device speech failed ($error)"))
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (!cont.isActive) return
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        cont.resume(SttResult(text, SystemClock.elapsedRealtime() - tStart, loadedEngineLabel))
                    }
                })
                sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                })
            }
        } finally {
            sr.destroy()
        }
    }

    internal fun buildSherpaConfig(dir: File): OfflineRecognizerConfig? {
        val tokens = File(dir, "tokens.txt")
        if (!tokens.isFile) return null
        val files = dir.listFiles()?.associateBy { it.name }.orEmpty()

        // Parakeet TDT (encoder/decoder/joiner int8)
        val enc = files["encoder.int8.onnx"] ?: files["encoder.onnx"]
        val dec = files["decoder.int8.onnx"] ?: files["decoder.onnx"]
        val join = files["joiner.int8.onnx"] ?: files["joiner.onnx"]
        if (enc != null && dec != null && join != null) {
            return OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = enc.absolutePath,
                        decoder = dec.absolutePath,
                        joiner = join.absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    modelType = "nemo_transducer",
                    numThreads = 4,
                    provider = "cpu",
                ),
            )
        }

        // Moonshine v1 (preprocess/encode/uncached_decode/cached_decode)
        val pre = files["preprocess.onnx"]
        val mEnc = files["encode.int8.onnx"] ?: files["encode.onnx"]
        val uncached = files["uncached_decode.int8.onnx"] ?: files["uncached_decode.onnx"]
        val cached = files["cached_decode.int8.onnx"] ?: files["cached_decode.onnx"]
        if (pre != null && mEnc != null && uncached != null && cached != null) {
            return OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    moonshine = OfflineMoonshineModelConfig(
                        preprocessor = pre.absolutePath,
                        encoder = mEnc.absolutePath,
                        uncachedDecoder = uncached.absolutePath,
                        cachedDecoder = cached.absolutePath,
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = 4,
                    provider = "cpu",
                ),
            )
        }

        return null
    }

    suspend fun release() = withContext(Dispatchers.IO) {
        mutex.withLock {
            releaseSherpaLocked()
        }
    }

    private fun releaseSherpaLocked() {
        try {
            recognizer?.release()
        } catch (_: Exception) {
        }
        try {
            cachedVad?.release()
        } catch (_: Exception) {
        }
        recognizer = null
        cachedVad = null
        cachedVadPath = null
        loadedModelDir = null
    }
}

internal fun OfflineRecognizer.transcribe(samples: FloatArray, sampleRate: Int): String {
    val stream = createStream()
    return try {
        stream.acceptWaveform(samples, sampleRate)
        decode(stream)
        getResult(stream).text.trim()
    } finally {
        stream.release()
    }
}
