package com.skydive.pixel.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.skydive.pixel.accessibility.SetOfMarkAnnotator
import com.skydive.pixel.accessibility.SkydiveAccessibilityService
import com.skydive.pixel.ai.LiteRtVisionEngine
import com.skydive.pixel.ai.LocalSpeechEngine
import com.skydive.pixel.ai.ModelCatalog
import com.skydive.pixel.ai.ModelDownloadManager
import com.skydive.pixel.ai.ModelSpec
import com.skydive.pixel.ai.VoiceFeedbackEngine
import com.skydive.pixel.core.ActionParser
import com.skydive.pixel.core.AgentAction
import com.skydive.pixel.core.AgentStatus
import com.skydive.pixel.core.AgentUiState
import com.skydive.pixel.core.ExecutionRoute
import com.skydive.pixel.core.ExecutionStep
import com.skydive.pixel.core.FastPathRouter
import com.skydive.pixel.core.SafetyGuard
import com.skydive.pixel.core.SafetyVerdict
import com.skydive.pixel.core.UiSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class AgentOrchestrator private constructor(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val appIndex = AppLauncherIndex(context)
    val downloadManager = ModelDownloadManager(context)
    val visionEngine = LiteRtVisionEngine(context)
    val speechEngine = LocalSpeechEngine(context)
    private val tts = VoiceFeedbackEngine(context)

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _uiState = MutableStateFlow(loadInitialUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    private val _installedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val installedModelIds: StateFlow<Set<String>> = _installedModelIds.asStateFlow()

    private var activeJob: Job? = null
    private val cancelledFlag = AtomicBoolean(false)

    init {
        refreshInstalledModels()
        // Mirror state updates directly to the floating accessibility overlay
        scope.launch {
            _uiState.collect { state ->
                SkydiveAccessibilityService.getInstance()?.updateOverlayState(state)
            }
        }
    }

    fun refreshInstalledModels() {
        val installed = ModelCatalog.all
            .filter { ModelCatalog.isInstalled(context, it) }
            .map { it.id }
            .toSet()
        _installedModelIds.value = installed
        val sttLabel = when {
            ModelCatalog.ID_PARAKEET_V3 in installed && _uiState.value.activeSttModelId == ModelCatalog.ID_PARAKEET_V3 ->
                "Parakeet TDT v3"
            ModelCatalog.ID_MOONSHINE_TINY_EN in installed && _uiState.value.activeSttModelId == ModelCatalog.ID_MOONSHINE_TINY_EN ->
                "Moonshine Tiny EN"
            ModelCatalog.ID_PARAKEET_V3 in installed -> "Parakeet TDT v3"
            ModelCatalog.ID_MOONSHINE_TINY_EN in installed -> "Moonshine Tiny EN"
            else -> "Android Offline STT"
        }
        _uiState.update { it.copy(sttBackendLabel = sttLabel) }
    }

    fun downloadModel(spec: ModelSpec) {
        if (downloadManager.isDownloading(spec.id)) return
        val job = scope.launch {
            val result = downloadManager.download(spec)
            refreshInstalledModels()
            if (result.isSuccess) {
                logStep(
                    transcript = "",
                    route = ExecutionRoute.SYSTEM,
                    summary = "Downloaded ${spec.title}",
                    latencyMs = 0L,
                )
            }
        }
        downloadManager.registerJob(spec.id, job)
    }

    fun cancelDownload(modelId: String) {
        downloadManager.cancel(modelId)
    }

    fun deleteModel(spec: ModelSpec) {
        scope.launch {
            if (spec.id == _uiState.value.activeVlmModelId) {
                visionEngine.unload()
                _uiState.update { it.copy(activeBackendLabel = "Not loaded") }
            }
            downloadManager.delete(spec)
            refreshInstalledModels()
        }
    }

    fun preloadVlm(spec: ModelSpec) {
        scope.launch {
            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING_NPU,
                    statusMessage = "Loading ${spec.title}…",
                    activeVlmModelId = spec.id,
                )
            }
            val result = visionEngine.ensureLoaded(spec)
            if (result.isSuccess) {
                val backend = result.getOrThrow()
                _uiState.update {
                    it.copy(
                        status = AgentStatus.IDLE,
                        activeBackendLabel = backend,
                        statusMessage = "Loaded on $backend",
                    )
                }
                logStep("", ExecutionRoute.SYSTEM, "Loaded ${spec.title} on $backend", 0L)
            } else {
                val err = result.exceptionOrNull()?.message ?: "Failed to load model"
                _uiState.update {
                    it.copy(
                        status = AgentStatus.ERROR,
                        activeBackendLabel = "Load failed",
                        lastError = err,
                        statusMessage = err,
                    )
                }
            }
        }
    }

    fun unloadVlm() {
        scope.launch {
            visionEngine.unload()
            _uiState.update { it.copy(activeBackendLabel = "Not loaded", statusMessage = "Model unloaded") }
        }
    }

    fun setOverlayVisible(visible: Boolean) {
        _uiState.update { it.copy(overlayVisible = visible) }
        prefs.edit().putBoolean(KEY_OVERLAY_VISIBLE, visible).apply()
        SkydiveAccessibilityService.getInstance()?.setOverlayVisible(visible)
    }

    fun setBackgroundServiceEnabled(enabled: Boolean) {
        if (enabled && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _uiState.update {
                it.copy(
                    backgroundServiceEnabled = false,
                    status = AgentStatus.ERROR,
                    lastError = "Allow Microphone permission before starting background mic notification.",
                    statusMessage = "Mic permission required",
                )
            }
            return
        }
        _uiState.update { it.copy(backgroundServiceEnabled = enabled) }
        val intent = Intent(context, VoiceAgentForegroundService::class.java)
        try {
            if (enabled) {
                intent.action = VoiceAgentForegroundService.ACTION_START
                context.startForegroundService(intent)
            } else {
                intent.action = VoiceAgentForegroundService.ACTION_STOP
                context.startService(intent)
            }
        } catch (t: Throwable) {
            _uiState.update {
                it.copy(
                    backgroundServiceEnabled = false,
                    status = AgentStatus.ERROR,
                    lastError = t.message ?: "Unable to start background service",
                    statusMessage = "Service error",
                )
            }
        }
    }

    fun setAutoSpeak(enabled: Boolean) {
        _uiState.update { it.copy(autoSpeak = enabled) }
        prefs.edit().putBoolean(KEY_AUTO_SPEAK, enabled).apply()
    }

    fun setThinkingEnabled(enabled: Boolean) {
        _uiState.update { it.copy(thinkingEnabled = enabled) }
        prefs.edit().putBoolean(KEY_THINKING_ENABLED, enabled).apply()
    }

    fun setSendCountdownMs(ms: Long) {
        val clamped = ms.coerceIn(1000L, 5000L)
        _uiState.update { it.copy(sendCountdownMs = clamped) }
        prefs.edit().putLong(KEY_SEND_COUNTDOWN_MS, clamped).apply()
    }

    fun selectVlmModel(modelId: String) {
        _uiState.update { it.copy(activeVlmModelId = modelId) }
        prefs.edit().putString(KEY_ACTIVE_VLM_ID, modelId).apply()
    }

    fun selectSttModel(modelId: String) {
        _uiState.update { it.copy(activeSttModelId = modelId) }
        prefs.edit().putString(KEY_ACTIVE_STT_ID, modelId).apply()
        refreshInstalledModels()
    }

    fun toggleVoiceCapture() {
        val current = _uiState.value.status
        if (current == AgentStatus.LISTENING) {
            speechEngine.requestStopListening()
            return
        }
        if (current == AgentStatus.COUNTDOWN || current == AgentStatus.THINKING_NPU || current == AgentStatus.FAST_PATH) {
            stopNow("Cancelled by tap")
            return
        }
        startVoiceCommand()
    }

    fun startVoiceCommand() {
        cancelRunningJob()
        cancelledFlag.set(false)
        tts.stop()

        activeJob = scope.launch {
            _uiState.update {
                it.copy(
                    status = AgentStatus.LISTENING,
                    transcript = "",
                    activeAnswer = "",
                    statusMessage = "Listening…",
                    lastError = "",
                )
            }
            try {
                val stt = speechEngine.listenOnce(
                    preferredSttId = _uiState.value.activeSttModelId,
                    onPartialState = { msg ->
                        _uiState.update {
                            it.copy(
                                status = if (msg.startsWith("Transcribing")) AgentStatus.TRANSCRIBING else it.status,
                                statusMessage = msg,
                            )
                        }
                    },
                )
                _uiState.update { it.copy(sttBackendLabel = stt.engineLabel) }
                if (stt.text.isBlank()) {
                    _uiState.update { it.copy(status = AgentStatus.IDLE, statusMessage = "No speech detected") }
                    return@launch
                }
                processCommand(stt.text, sttLatencyMs = stt.latencyMs)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        status = AgentStatus.ERROR,
                        lastError = t.message ?: "Voice capture error",
                        statusMessage = "Mic error",
                    )
                }
            }
        }
    }

    fun submitTextCommand(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (FastPathRouter.isStopCommand(trimmed)) {
            stopNow("Voice/text STOP received")
            return
        }
        cancelRunningJob()
        cancelledFlag.set(false)
        tts.stop()
        activeJob = scope.launch {
            processCommand(trimmed, sttLatencyMs = null)
        }
    }

    fun stopNow(reason: String = "Stopped") {
        cancelledFlag.set(true)
        speechEngine.requestStopListening()
        visionEngine.cancelActiveInference()
        tts.stop()
        activeJob?.cancel()
        activeJob = null
        _uiState.update {
            it.copy(
                status = AgentStatus.IDLE,
                statusMessage = reason,
                countdownRemainingMs = 0L,
                pendingSendLabel = "",
            )
        }
        logStep("", ExecutionRoute.SAFETY, "STOP: $reason", 0L)
    }

    private suspend fun processCommand(transcript: String, sttLatencyMs: Long?) {
        val startMs = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                transcript = transcript,
                activeAnswer = "",
                status = AgentStatus.FAST_PATH,
                statusMessage = "Checking screen layout…",
                lastError = "",
            )
        }

        if (FastPathRouter.isStopCommand(transcript)) {
            stopNow("Stopped by voice")
            return
        }

        val service = SkydiveAccessibilityService.getInstance()
        val snapshot = service?.captureUiSnapshot() ?: UiSnapshot("", 1080, 2400, emptyList())
        val apps = appIndex.getApps()

        val routed = FastPathRouter.route(transcript, snapshot, apps)
        if (routed !is AgentAction.EscalateToVision) {
            when (
                executeWithSafety(
                    action = routed,
                    snapshot = snapshot,
                    service = service,
                    userCommand = transcript,
                    route = ExecutionRoute.FAST_PATH,
                    startMs = startMs,
                    sttLatencyMs = sttLatencyMs,
                )
            ) {
                ExecutionOutcome.EXECUTED -> {
                    if (_uiState.value.status == AgentStatus.FAST_PATH) {
                        _uiState.update { it.copy(status = AgentStatus.IDLE, statusMessage = "Done") }
                    }
                    return
                }
                ExecutionOutcome.BLOCKED, ExecutionOutcome.CANCELLED -> return
                ExecutionOutcome.FAILED -> {
                    // Fall through to Gemma 4 Vision if fast-path tap/type failed on live UI
                }
            }
        }

        // Escalate to Gemma 4 Tensor G6 NPU Vision loop
        runVisionLoop(
            goal = transcript,
            service = service,
            sttLatencyMs = sttLatencyMs,
            overallStartMs = startMs,
        )
    }

    private suspend fun runVisionLoop(
        goal: String,
        service: SkydiveAccessibilityService?,
        sttLatencyMs: Long?,
        overallStartMs: Long,
    ) {
        if (service == null) {
            val msg = "Enable Skydive Accessibility Service to read and control the screen."
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, statusMessage = msg) }
            return
        }

        val vlmSpec = ModelCatalog.findAnyInstalledVlm(context, _uiState.value.activeVlmModelId)
        if (vlmSpec == null) {
            val msg = "Download Gemma 4 E2B (Tensor G6 NPU) in Models to enable vision & visual Q&A."
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, statusMessage = "VLM not downloaded") }
            logStep(goal, ExecutionRoute.VISION_NPU, "VLM missing", System.currentTimeMillis() - overallStartMs, sttLatencyMs, msg)
            return
        }

        val stepHistory = mutableListOf<String>()
        val maxSteps = 6

        for (stepIdx in 1..maxSteps) {
            if (cancelledFlag.get()) return

            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING_NPU,
                    statusMessage = "Step $stepIdx: analyzing screen on NPU…",
                )
            }

            val stepStart = System.currentTimeMillis()
            val snapshot = service.captureUiSnapshot()
            val bitmap = service.captureScreenshotBitmap()
            if (bitmap == null) {
                val msg = "Screen capture failed (Android blocked screenshot on this screen?)."
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, statusMessage = msg) }
                return
            }

            val jpegBytes = try {
                SetOfMarkAnnotator.annotateToJpeg(bitmap, snapshot, drawBadges = true)
            } finally {
                bitmap.recycle()
            }

            val uiSummary = snapshot.toCompactPromptString(maxNodes = 70)
            val result = visionEngine.analyzeScreenAndDecide(
                spec = vlmSpec,
                goal = goal,
                screenshotJpeg = jpegBytes,
                uiTreeSummary = uiSummary,
                stepHistory = stepHistory,
                thinkingEnabled = _uiState.value.thinkingEnabled,
            )

            if (cancelledFlag.get()) return

            if (result.isFailure) {
                val err = result.exceptionOrNull()?.message ?: "Vision inference failed"
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = err, statusMessage = "NPU error") }
                logStep(goal, ExecutionRoute.VISION_NPU, "Inference error", System.currentTimeMillis() - stepStart, sttLatencyMs, err)
                return
            }

            val visionRes = result.getOrThrow()
            _uiState.update { it.copy(activeBackendLabel = visionRes.backendLabel) }

            val action = ActionParser.parse(visionRes.rawText)
            when (action) {
                is AgentAction.Answer -> {
                    _uiState.update {
                        it.copy(
                            status = if (it.autoSpeak) AgentStatus.SPEAKING else AgentStatus.IDLE,
                            activeAnswer = action.text,
                            statusMessage = "${visionRes.backendLabel} • ${visionRes.latencyMs}ms",
                        )
                    }
                    logStep(
                        transcript = goal,
                        route = ExecutionRoute.VISION_NPU,
                        summary = action.text.take(80),
                        latencyMs = visionRes.latencyMs,
                        sttLatencyMs = if (stepIdx == 1) sttLatencyMs else null,
                        detail = visionRes.backendLabel,
                    )
                    if (_uiState.value.autoSpeak) {
                        tts.speak(action.text)
                        delay(1500L)
                        if (_uiState.value.status == AgentStatus.SPEAKING) {
                            _uiState.update { it.copy(status = AgentStatus.IDLE) }
                        }
                    }
                    return
                }

                is AgentAction.Done -> {
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.IDLE,
                            activeAnswer = action.summary,
                            statusMessage = action.summary,
                        )
                    }
                    logStep(goal, ExecutionRoute.VISION_NPU, "Done: ${action.summary}", visionRes.latencyMs, if (stepIdx == 1) sttLatencyMs else null, visionRes.backendLabel)
                    return
                }

                is AgentAction.Wait -> {
                    stepHistory.add("Waited ${action.ms}ms")
                    delay(action.ms)
                }

                else -> {
                    val outcome = executeWithSafety(
                        action = action,
                        snapshot = snapshot,
                        service = service,
                        userCommand = goal,
                        route = ExecutionRoute.VISION_NPU,
                        startMs = stepStart,
                        sttLatencyMs = if (stepIdx == 1) sttLatencyMs else null,
                    )
                    if (outcome == ExecutionOutcome.BLOCKED || outcome == ExecutionOutcome.CANCELLED) {
                        return
                    }
                    stepHistory.add(describeAction(action))
                    delay(500L) // Let UI settle before next step
                }
            }
        }

        _uiState.update { it.copy(status = AgentStatus.IDLE, statusMessage = "Reached step limit") }
    }

    private enum class ExecutionOutcome {
        EXECUTED,
        FAILED,
        BLOCKED,
        CANCELLED,
    }

    private suspend fun executeWithSafety(
        action: AgentAction,
        snapshot: UiSnapshot,
        service: SkydiveAccessibilityService?,
        userCommand: String,
        route: ExecutionRoute,
        startMs: Long,
        sttLatencyMs: Long?,
    ): ExecutionOutcome {
        if (action is AgentAction.Stop) {
            stopNow("Stopped")
            return ExecutionOutcome.CANCELLED
        }

        val safety = SafetyGuard.evaluate(action, snapshot, userCommand)
        if (safety.verdict == SafetyVerdict.BLOCK_PAYMENT) {
            val latency = System.currentTimeMillis() - startMs
            _uiState.update {
                it.copy(
                    status = AgentStatus.BLOCKED,
                    statusMessage = safety.reason,
                    activeAnswer = safety.reason,
                )
            }
            logStep(userCommand, ExecutionRoute.SAFETY, "BLOCKED: ${safety.targetLabel}", latency, sttLatencyMs, safety.reason)
            if (_uiState.value.autoSpeak) {
                tts.speak("Blocked. I cannot perform payments or purchases.")
            }
            return ExecutionOutcome.BLOCKED
        }

        if (safety.verdict == SafetyVerdict.CONFIRM_BEFORE_ACTION) {
            val allowed = runInterruptibleCountdown(safety.targetLabel, _uiState.value.sendCountdownMs)
            if (!allowed) {
                logStep(userCommand, ExecutionRoute.SAFETY, "CANCELLED before sending: ${safety.targetLabel}", System.currentTimeMillis() - startMs, sttLatencyMs)
                return ExecutionOutcome.CANCELLED
            }
        }

        val ok = when (action) {
            is AgentAction.LaunchApp -> {
                val pkg = action.packageName.ifBlank { appIndex.findBestPackageByName(action.appName).orEmpty() }
                if (pkg.isNotBlank()) appIndex.launch(pkg) else false
            }

            is AgentAction.Navigate -> service?.executeGlobalNavigation(action.target) == true
            is AgentAction.Scroll -> service?.executeScroll(action.direction) == true
            is AgentAction.TapNode -> service?.executeTapNode(action.nodeId, snapshot) == true
            is AgentAction.TapCoordinate -> service?.executeTapNormalized(action.normX, action.normY) == true
            is AgentAction.TypeText -> service?.executeTypeText(action.text, action.nodeId, snapshot, action.submit) == true
            else -> false
        }

        val latency = System.currentTimeMillis() - startMs
        if (ok) {
            logStep(userCommand, route, describeAction(action), latency, sttLatencyMs, if (route == ExecutionRoute.FAST_PATH) "Zero-model UI tree" else _uiState.value.activeBackendLabel)
        }
        return if (ok) ExecutionOutcome.EXECUTED else ExecutionOutcome.FAILED
    }

    /**
     * Gives the user a live countdown window before sending messages, posting, deleting, or calling.
     * Saying "stop" / "cancel" OR tapping the overlay STOP button aborts before the tap fires.
     */
    private suspend fun runInterruptibleCountdown(targetLabel: String, totalMs: Long): Boolean {
        val aborted = AtomicBoolean(false)
        _uiState.update {
            it.copy(
                status = AgentStatus.COUNTDOWN,
                pendingSendLabel = targetLabel,
                countdownTotalMs = totalMs,
                countdownRemainingMs = totalMs,
                statusMessage = "Say STOP to cancel \"$targetLabel\"",
            )
        }

        // Listen concurrently for "stop" / "cancel"
        val stopListener = scope.async {
            try {
                val heard = speechEngine.listenOnce(
                    preferredSttId = _uiState.value.activeSttModelId,
                    maxDurationMs = totalMs,
                )
                if (FastPathRouter.isStopCommand(heard.text)) {
                    aborted.set(true)
                }
            } catch (_: Exception) {
            }
        }

        var remaining = totalMs
        val tick = 100L
        while (remaining > 0L && !aborted.get() && !cancelledFlag.get()) {
            _uiState.update { it.copy(countdownRemainingMs = remaining) }
            delay(tick)
            remaining -= tick
        }

        speechEngine.requestStopListening()
        stopListener.cancel()

        if (aborted.get() || cancelledFlag.get()) {
            _uiState.update {
                it.copy(
                    status = AgentStatus.IDLE,
                    countdownRemainingMs = 0L,
                    pendingSendLabel = "",
                    statusMessage = "Cancelled before sending",
                )
            }
            return false
        }

        _uiState.update { it.copy(countdownRemainingMs = 0L, pendingSendLabel = "") }
        return true
    }

    private fun describeAction(action: AgentAction): String = when (action) {
        is AgentAction.TapNode -> "Tap \"${action.label.ifBlank { "#${action.nodeId}" }}\""
        is AgentAction.TapCoordinate -> "Tap (${action.normX}, ${action.normY}) ${action.reason}".trim()
        is AgentAction.TypeText -> "Type \"${action.text}\"${if (action.submit) " + Enter" else ""}"
        is AgentAction.Scroll -> "Scroll ${action.direction.name.lowercase()}"
        is AgentAction.Navigate -> "Navigate ${action.target.name.lowercase()}"
        is AgentAction.LaunchApp -> "Open ${action.appName}"
        is AgentAction.Answer -> action.text
        is AgentAction.Done -> action.summary
        is AgentAction.Wait -> "Wait ${action.ms}ms"
        is AgentAction.Blocked -> "Blocked: ${action.reason}"
        is AgentAction.EscalateToVision -> "Escalate: ${action.reason}"
        is AgentAction.Stop -> "Stop"
    }

    private fun logStep(
        transcript: String,
        route: ExecutionRoute,
        summary: String,
        latencyMs: Long,
        sttLatencyMs: Long? = null,
        detail: String = "",
    ) {
        val step = ExecutionStep(
            transcript = transcript,
            route = route,
            actionSummary = summary,
            latencyMs = latencyMs,
            sttLatencyMs = sttLatencyMs,
            detail = detail,
        )
        _uiState.update { it.copy(history = (listOf(step) + it.history).take(40)) }
    }

    private fun cancelRunningJob() {
        speechEngine.requestStopListening()
        visionEngine.cancelActiveInference()
        activeJob?.cancel()
        activeJob = null
    }

    private fun loadInitialUiState(): AgentUiState = AgentUiState(
        overlayVisible = prefs.getBoolean(KEY_OVERLAY_VISIBLE, true),
        autoSpeak = prefs.getBoolean(KEY_AUTO_SPEAK, true),
        thinkingEnabled = prefs.getBoolean(KEY_THINKING_ENABLED, false),
        sendCountdownMs = prefs.getLong(KEY_SEND_COUNTDOWN_MS, 2500L).coerceIn(1000L, 5000L),
        activeVlmModelId = prefs.getString(KEY_ACTIVE_VLM_ID, ModelCatalog.ID_GEMMA4_E2B_G6)
            ?: ModelCatalog.ID_GEMMA4_E2B_G6,
        activeSttModelId = prefs.getString(KEY_ACTIVE_STT_ID, ModelCatalog.ID_PARAKEET_V3)
            ?: ModelCatalog.ID_PARAKEET_V3,
    )

    companion object {
        private const val PREFS_NAME = "skydive_prefs"
        private const val KEY_OVERLAY_VISIBLE = "overlay_visible"
        private const val KEY_AUTO_SPEAK = "auto_speak"
        private const val KEY_THINKING_ENABLED = "thinking_enabled"
        private const val KEY_SEND_COUNTDOWN_MS = "send_countdown_ms"
        private const val KEY_ACTIVE_VLM_ID = "active_vlm_id"
        private const val KEY_ACTIVE_STT_ID = "active_stt_id"

        @Volatile
        private var instance: AgentOrchestrator? = null

        fun getInstance(context: Context): AgentOrchestrator =
            instance ?: synchronized(this) {
                instance ?: AgentOrchestrator(context.applicationContext).also { instance = it }
            }
    }
}
