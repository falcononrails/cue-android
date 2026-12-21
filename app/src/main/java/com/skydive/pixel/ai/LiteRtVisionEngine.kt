package com.skydive.pixel.ai

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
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
 * Keeps two pre-warmed template conversations (UI action + visual Q&A) with prefilled system
 * prompts and clones them per call so the Tensor G6 NPU avoids re-prefilling static tokens.
 */
class LiteRtVisionEngine(private val context: Context) {

    private val engineMutex = Mutex()
    private var engine: Engine? = null
    private var uiTemplate: Conversation? = null
    private var qaTemplate: Conversation? = null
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

    @OptIn(ExperimentalApi::class)
    private fun ensureLoadedLocked(spec: ModelSpec): Result<String> {
        val file = ModelCatalog.targetPath(context, spec)
        if (!file.isFile) {
            return Result.failure(IllegalStateException("Model not found: ${file.name}"))
        }
        if (engine != null && engine?.isInitialized() == true && loadedModelPath == file.absolutePath) {
            return Result.success(activeBackendLabel)
        }
        releaseLocked()

        ExperimentalFlags.visualTokenBudget = 280
        ExperimentalFlags.enableNeonForNpuGreedySampling = true

        val candidates = buildBackendCandidates(spec)
        var lastError: Throwable? = null
        for ((label, mainBackend, visionBackend) in candidates) {
            try {
                val t0 = System.currentTimeMillis()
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

                // Pre-warm two KV-cache template slots (one for UI actions, one for visual Q&A).
                uiTemplate = tryWarmTemplate(newEngine, SYSTEM_PROMPT, maxOut = 96)
                qaTemplate = tryWarmTemplate(newEngine, QA_SYSTEM_PROMPT, maxOut = 192)

                Log.i(
                    "SkydivePixel",
                    "Loaded ${spec.filename} on $label in ${System.currentTimeMillis() - t0}ms (warmSlots=${uiTemplate != null}/${qaTemplate != null})",
                )
                return Result.success(label)
            } catch (t: Throwable) {
                Log.w("SkydivePixel", "Backend $label failed: ${t.message}")
                lastError = t
            }
        }
        activeBackendLabel = "Load failed"
        return Result.failure(lastError ?: IllegalStateException("Failed to initialize LiteRT-LM engine"))
    }

    private fun tryWarmTemplate(eng: Engine, systemPrompt: String, maxOut: Int): Conversation? =
        try {
            eng.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemPrompt),
                    samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.1),
                    maxOutputToken = maxOut,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    prefillPrefaceOnInit = true,
                ),
            )
        } catch (t: Throwable) {
            Log.w("SkydivePixel", "Warm KV slot skipped: ${t.message}")
            null
        }

    @OptIn(ExperimentalApi::class)
    suspend fun analyzeScreenAndDecide(
        spec: ModelSpec,
        goal: String,
        screenshotJpeg: ByteArray,
        uiTreeSummary: String,
        stepHistory: List<String>,
        visualTokenBudget: Int = 140,
        isVisualQa: Boolean = false,
    ): Result<VisionInferenceResult> = withContext(Dispatchers.IO) {
        engineMutex.withLock {
            val loaded = ensureLoadedLocked(spec)
            if (loaded.isFailure) {
                return@withLock Result.failure(loaded.exceptionOrNull()!!)
            }
            val eng = engine ?: return@withLock Result.failure(IllegalStateException("Engine not initialized"))

            val t0 = System.currentTimeMillis()
            var conversation: Conversation? = null
            var clonedFromWarm = false
            try {
                ExperimentalFlags.visualTokenBudget = visualTokenBudget
                val template = if (isVisualQa) qaTemplate else uiTemplate
                conversation = if (template != null && template.isAlive) {
                    try {
                        template.clone().also { clonedFromWarm = true }
                    } catch (_: Throwable) {
                        null
                    }
                } else {
                    null
                }
                if (conversation == null) {
                    val config = ConversationConfig(
                        systemInstruction = Contents.of(if (isVisualQa) QA_SYSTEM_PROMPT else SYSTEM_PROMPT),
                        samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.1),
                        maxOutputToken = if (isVisualQa) 192 else 96,
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                    )
                    conversation = eng.createConversation(config)
                }
                activeConversation.set(conversation)

                val prompt = if (isVisualQa) {
                    "Question: $goal"
                } else {
                    buildString {
                        append("Goal: ").appendLine(goal)
                        if (stepHistory.isNotEmpty()) {
                            append("Done: ").appendLine(stepHistory.takeLast(3).joinToString("; "))
                        }
                        if (uiTreeSummary.isNotBlank()) {
                            appendLine("UI:")
                            appendLine(uiTreeSummary)
                        }
                        append("JSON:")
                    }
                }

                val message = Message.user(
                    Contents.of(
                        Content.ImageBytes(screenshotJpeg),
                        Content.Text(prompt),
                    ),
                )
                val response = conversation.sendMessage(message)
                val rawText = response.toString()
                val latencyMs = System.currentTimeMillis() - t0
                Log.i(
                    "SkydivePixel",
                    "NPU($activeBackendLabel) warm=$clonedFromWarm budget=$visualTokenBudget qa=$isVisualQa latency=${latencyMs}ms raw=${rawText.take(120)}",
                )
                Result.success(
                    VisionInferenceResult(
                        rawText = rawText,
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
            uiTemplate?.close()
        } catch (_: Exception) {
        }
        try {
            qaTemplate?.close()
        } catch (_: Exception) {
        }
        uiTemplate = null
        qaTemplate = null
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
        private val QA_SYSTEM_PROMPT =
            "Answer concisely from the phone screenshot in 1-2 short sentences."

        private val SYSTEM_PROMPT = """
Android UI agent. Never pay/buy/checkout/subscribe. Reply with ONE JSON object only:
{"action":"tap_id","id":12,"reason":"..."}
{"action":"tap_xy","x":500,"y":320,"reason":"..."}
{"action":"circle_id","id":12,"reason":"..."}
{"action":"circle_xy","x":500,"y":320,"reason":"..."}
{"action":"type","id":4,"text":"...","submit":true}
{"action":"scroll","direction":"down"}
{"action":"navigate","target":"back"}
{"action":"launch_app","app":"Photos"}
{"action":"answer","text":"..."}
{"action":"done","summary":"..."}
{"action":"blocked","reason":"..."}
Prefer tap_id matching numbered screenshot badges. Use circle_id/circle_xy when asked to circle, highlight, or where something is on screen (without tapping). If target app is not on screen, use launch_app. Never guess an unrelated icon.
        """.trimIndent()
    }
}
