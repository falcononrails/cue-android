package com.skydive.pixel.ai

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference

data class VisionInferenceResult(
    val rawText: String,
    val latencyMs: Long,
    val backendLabel: String,
)

/**
 * On-device Vision-Language Engine powered by Google LiteRT-LM (Gemma 4 E2B Tensor G6 NPU).
 *
 * Automatically picks Backend.NPU(nativeLibraryDir) for AOT Tensor G6 models and falls back
 * gracefully to GPU -> CPU if NPU initialization fails on non-Tensor hardware or general models.
 */
class LiteRtVisionEngine(private val context: Context) {

    private val engineMutex = Mutex()
    private var engine: Engine? = null
    private var loadedModelPath: String? = null
    private val activeConversation = AtomicReference<Conversation?>(null)

    @Volatile
    var activeBackendLabel: String = "Not loaded"
        private set

    suspend fun ensureLoaded(spec: ModelSpec): Result<String> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            ensureLoadedLocked(spec)
        }
    }

    private fun ensureLoadedLocked(spec: ModelSpec): Result<String> {
        val file = ModelCatalog.targetPath(context, spec)
        if (!file.isFile) {
            return Result.failure(IllegalStateException("Model not found: ${file.name}"))
        }
        if (engine != null && engine?.isInitialized() == true && loadedModelPath == file.absolutePath) {
            return Result.success(activeBackendLabel)
        }
        releaseLocked()

        val candidates = buildBackendCandidates(spec)
        var lastError: Throwable? = null
        for ((label, mainBackend, visionBackend) in candidates) {
            try {
                val config = EngineConfig(
                    modelPath = file.absolutePath,
                    backend = mainBackend,
                    visionBackend = visionBackend,
                    maxNumTokens = 4096,
                    maxNumImages = 1,
                    cacheDir = File(context.cacheDir, "litertlm").apply { mkdirs() }.absolutePath,
                )
                val newEngine = Engine(config)
                newEngine.initialize()
                engine = newEngine
                loadedModelPath = file.absolutePath
                activeBackendLabel = label
                return Result.success(label)
            } catch (t: Throwable) {
                lastError = t
            }
        }
        activeBackendLabel = "Load failed"
        return Result.failure(lastError ?: IllegalStateException("Failed to initialize LiteRT-LM engine"))
    }

    suspend fun analyzeScreenAndDecide(
        spec: ModelSpec,
        goal: String,
        screenshotJpeg: ByteArray,
        uiTreeSummary: String,
        stepHistory: List<String>,
        thinkingEnabled: Boolean = false,
    ): Result<VisionInferenceResult> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val loaded = ensureLoadedLocked(spec)
            if (loaded.isFailure) {
                return@withLock Result.failure(loaded.exceptionOrNull()!!)
            }
            val eng = engine ?: return@withLock Result.failure(IllegalStateException("Engine not initialized"))

            val t0 = System.currentTimeMillis()
            var conversation: Conversation? = null
            try {
                val config = ConversationConfig(
                    systemInstruction = Contents.of(SYSTEM_PROMPT),
                    samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.15),
                    maxOutputToken = if (thinkingEnabled) 768 else 320,
                    thinkingConfig = ThinkingConfig(enableThinking = thinkingEnabled),
                )
                conversation = eng.createConversation(config)
                activeConversation.set(conversation)

                val historyText = if (stepHistory.isEmpty()) {
                    "None yet."
                } else {
                    stepHistory.takeLast(5).joinToString("\n") { "- $it" }
                }

                val prompt = buildString {
                    appendLine("USER GOAL: $goal")
                    appendLine("PREVIOUS STEPS:\n$historyText")
                    appendLine("UI ELEMENTS (matching numbered badges on the screenshot):")
                    appendLine(uiTreeSummary)
                    appendLine()
                    appendLine("Return ONLY one JSON object.")
                }

                val message = Message.user(
                    Contents.of(
                        Content.ImageBytes(screenshotJpeg),
                        Content.Text(prompt),
                    ),
                )
                val response = conversation.sendMessage(message)
                val latencyMs = System.currentTimeMillis() - t0
                Result.success(
                    VisionInferenceResult(
                        rawText = response.toString(),
                        latencyMs = latencyMs,
                        backendLabel = activeBackendLabel,
                    ),
                )
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                activeConversation.compareAndSet(conversation, null)
                try {
                    conversation?.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun cancelActiveInference() {
        try {
            activeConversation.get()?.cancelProcess()
        } catch (_: Exception) {
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        cancelActiveInference()
        try {
            engine?.close()
        } catch (_: Exception) {
        }
        engine = null
        loadedModelPath = null
        activeBackendLabel = "Not loaded"
    }

    private fun buildBackendCandidates(spec: ModelSpec): List<Triple<String, Backend, Backend>> {
        val nativeLibDir = context.applicationInfo.nativeLibraryDir
        return if (spec.isTensorG6Npu) {
            listOf(
                Triple("Tensor G6 NPU", Backend.NPU(nativeLibraryDir = nativeLibDir), Backend.NPU(nativeLibraryDir = nativeLibDir)),
                Triple("Tensor G6 NPU (CPU vision)", Backend.NPU(nativeLibraryDir = nativeLibDir), Backend.CPU(threadCount = 4)),
                Triple("GPU", Backend.GPU(), Backend.GPU()),
                Triple("CPU", Backend.CPU(threadCount = 4), Backend.CPU(threadCount = 4)),
            )
        } else {
            listOf(
                Triple("GPU", Backend.GPU(), Backend.GPU()),
                Triple("CPU", Backend.CPU(threadCount = 4), Backend.CPU(threadCount = 4)),
            )
        }
    }

    companion object {
        private val SYSTEM_PROMPT = """
You are Skydive Pixel, a fast on-device Android phone agent running locally on a Pixel 11 Pro.
You receive a screenshot with numbered cyan/emerald bounding-box badges [1], [2], ... and a compact list of UI elements.

SAFETY RULES (NEVER violate):
- NEVER pay, buy, purchase, checkout, place an order, subscribe, or transfer money. If the goal asks for a payment, return {"action":"blocked","reason":"Payment actions are disabled."}.

OUTPUT FORMAT:
Respond with ONLY a single compact JSON object (no markdown fences, no extra commentary):
- Tap a numbered element: {"action":"tap_id","id":12,"reason":"Open Photos tab"}
- Tap unnumbered area (normalized 0..1000): {"action":"tap_xy","x":500,"y":320,"reason":"Tap map pin"}
- Type into field: {"action":"type","id":4,"text":"ramen","submit":true}
- Scroll: {"action":"scroll","direction":"down"} (up/down/left/right)
- Navigate: {"action":"navigate","target":"back"} (home/back/recents/notifications)
- Launch app: {"action":"launch_app","app":"Maps"}
- Answer a visual question directly (e.g. menu prices, reading screen): {"action":"answer","text":"The cheapest ramen is Shoyu Ramen at ¥980."}
- Finish when goal is complete: {"action":"done","summary":"Opened Photos tab."}

Prefer "answer" immediately when the user asks a question visible on the current screen.
Prefer "tap_id" over "tap_xy" whenever a matching numbered badge exists.
        """.trimIndent()
    }
}
