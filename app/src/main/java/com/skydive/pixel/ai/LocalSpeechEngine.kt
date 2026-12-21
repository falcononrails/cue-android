package com.skydive.pixel.ai

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

data class SttResult(
    val text: String,
    val latencyMs: Long,
    val engineLabel: String,
)

/**
 * Dual-mode 100% local speech-to-text engine:
 * 1. Primary: sherpa-onnx v2.0.4 (Parakeet TDT 0.6B v3 int8 or Moonshine Tiny EN int8) + Silero VAD v5.
 * 2. Instant Fallback: Android on-device SpeechRecognizer (`EXTRA_PREFER_OFFLINE = true`).
 */
class LocalSpeechEngine(private val context: Context) {

    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var cachedVad: Vad? = null
    private var cachedVadPath: String? = null
    private var loadedModelDir: String? = null
    private var loadedEngineLabel: String = "Android Offline STT"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stopRequested = AtomicBoolean(false)
    private val activeAndroidRecognizer = AtomicReference<SpeechRecognizer?>(null)

    fun requestStopListening() {
        stopRequested.set(true)
        activeAndroidRecognizer.get()?.let { sr ->
            mainHandler.post {
                try {
                    sr.stopListening()
                } catch (_: Exception) {
                }
            }
        }
    }

    suspend fun ensureLoaded(preferredSttId: String): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val spec = ModelCatalog.findAnyInstalledStt(context, preferredSttId)
            if (spec == null) {
                loadedEngineLabel = "Android Offline STT"
                return@withLock loadedEngineLabel
            }
            val dir = ModelCatalog.targetPath(context, spec)
            if (recognizer != null && loadedModelDir == dir.absolutePath) {
                return@withLock loadedEngineLabel
            }
            releaseSherpaLocked()

            val config = buildSherpaConfig(dir)
            if (config == null) {
                loadedEngineLabel = "Android Offline STT"
                return@withLock loadedEngineLabel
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
            loadedEngineLabel
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun listenOnce(
        preferredSttId: String,
        maxDurationMs: Long = 20_000L,
        onPartialState: (String) -> Unit = {},
    ): SttResult {
        stopRequested.set(false)
        ensureLoaded(preferredSttId)

        val activeRec = recognizer
        return if (activeRec != null) {
            listenWithSherpa(activeRec, maxDurationMs, onPartialState)
        } else {
            listenWithAndroidOffline(onPartialState)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun listenWithSherpa(
        rec: OfflineRecognizer,
        maxDurationMs: Long,
        onPartialState: (String) -> Unit,
    ): SttResult = withContext(Dispatchers.IO) {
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
            mutex.withLock {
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
                                    threshold = 0.45f,
                                    minSilenceDuration = 0.28f,
                                    minSpeechDuration = 0.12f,
                                    windowSize = 512,
                                    maxSpeechDuration = (maxDurationMs / 1000f).coerceAtLeast(4f),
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
        }

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            vad?.release()
            return@withContext SttResult("", 0L, loadedEngineLabel)
        }

        val pcmChunks = ArrayDeque<FloatArray>(165)
        var speechStarted = false
        var silenceFrames = 0
        val startMs = System.currentTimeMillis()
        val window = 512
        val shortBuf = ShortArray(window)

        try {
            recorder.startRecording()
            var capturedSamples: FloatArray? = null

            while (currentCoroutineContext().isActive &&
                !stopRequested.get() &&
                System.currentTimeMillis() - startMs < maxDurationMs
            ) {
                val read = recorder.read(shortBuf, 0, window)
                if (read <= 0) continue

                val floats = FloatArray(read) { i -> shortBuf[i] / 32768.0f }
                if (pcmChunks.size >= 160) pcmChunks.removeFirst()
                pcmChunks.addLast(floats)

                if (vad != null) {
                    if (read == window) {
                        vad.acceptWaveform(floats)
                        if (vad.isSpeechDetected() && !speechStarted) {
                            speechStarted = true
                            onPartialState("Hearing speech…")
                        }
                        if (!vad.empty()) {
                            capturedSamples = vad.front().samples
                            vad.pop()
                            break
                        }
                    }
                } else {
                    // Simple RMS energy VAD fallback if silero_vad_v5.onnx isn't downloaded yet
                    var sumSq = 0.0
                    for (f in floats) sumSq += f * f
                    val rms = kotlin.math.sqrt(sumSq / floats.size)
                    if (rms > 0.025) {
                        if (!speechStarted) {
                            speechStarted = true
                            onPartialState("Hearing speech…")
                        }
                        silenceFrames = 0
                    } else if (speechStarted) {
                        silenceFrames++
                        if (silenceFrames > 10) break // ~320ms silence
                    }
                }
            }

            if (capturedSamples == null && vad != null) {
                vad.flush()
                if (!vad.empty()) {
                    capturedSamples = vad.front().samples
                    vad.pop()
                }
            }

            if (capturedSamples == null && speechStarted && pcmChunks.isNotEmpty()) {
                val total = pcmChunks.sumOf { it.size }
                val merged = FloatArray(total)
                var offset = 0
                for (chunk in pcmChunks) {
                    chunk.copyInto(merged, offset)
                    offset += chunk.size
                }
                capturedSamples = merged
            }

            recorder.stop()

            val samples = capturedSamples
            if (samples == null || (!speechStarted && samples.size < sampleRate / 4) || samples.size < sampleRate / 5) {
                return@withContext SttResult("", 0L, loadedEngineLabel)
            }

            onPartialState("Transcribing…")
            val t0 = System.currentTimeMillis()
            val stream = rec.createStream()
            val text = try {
                stream.acceptWaveform(samples, sampleRate)
                rec.decode(stream)
                rec.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
            val latencyMs = System.currentTimeMillis() - t0
            Log.i("SkydivePixel", "STT($loadedEngineLabel) decode=${latencyMs}ms text=\"$text\"")
            SttResult(text = text, latencyMs = latencyMs, engineLabel = loadedEngineLabel)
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
    ): SttResult = suspendCancellableCoroutine { cont ->
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                if (cont.isActive) cont.resume(SttResult("", 0L, "Unavailable"))
                return@post
            }
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            activeAndroidRecognizer.set(sr)
            var tStart = System.currentTimeMillis()
            var finished = false

            fun finish(result: SttResult) {
                if (finished) return
                finished = true
                activeAndroidRecognizer.compareAndSet(sr, null)
                try {
                    sr.destroy()
                } catch (_: Exception) {
                }
                if (cont.isActive) cont.resume(result)
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onPartialState("Listening…")
                }

                override fun onBeginningOfSpeech() {
                    onPartialState("Hearing speech…")
                }

                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    tStart = System.currentTimeMillis()
                    onPartialState("Transcribing…")
                }

                override fun onError(error: Int) {
                    finish(SttResult("", 0L, "Android Offline STT"))
                }

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    val latency = (System.currentTimeMillis() - tStart).coerceAtLeast(1L)
                    finish(SttResult(text, latency, "Android Offline STT"))
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!p.isNullOrBlank()) onPartialState(p)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            sr.startListening(intent)

            cont.invokeOnCancellation {
                activeAndroidRecognizer.compareAndSet(sr, null)
                mainHandler.post {
                    try {
                        sr.cancel()
                        sr.destroy()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun buildSherpaConfig(dir: File): OfflineRecognizerConfig? {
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
