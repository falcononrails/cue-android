package io.github.falcononrails.cue.agent

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.AlarmClock
import android.util.Log
import io.github.falcononrails.cue.accessibility.AndroidPointHost
import io.github.falcononrails.cue.accessibility.ScreenTextLocator
import io.github.falcononrails.cue.accessibility.SetOfMarkAnnotator
import io.github.falcononrails.cue.accessibility.CueAccessibilityService
import io.github.falcononrails.cue.ai.LiteRtVisionEngine
import io.github.falcononrails.cue.ai.LocalSpeechEngine
import io.github.falcononrails.cue.ai.ModelCatalog
import io.github.falcononrails.cue.ai.ModelDownloadManager
import io.github.falcononrails.cue.ai.ModelKind
import io.github.falcononrails.cue.ai.ModelSpec
import io.github.falcononrails.cue.core.ActionParser
import io.github.falcononrails.cue.core.AgentAction
import io.github.falcononrails.cue.core.AgentStatus
import io.github.falcononrails.cue.core.AgentUiState
import io.github.falcononrails.cue.core.AppSearch
import io.github.falcononrails.cue.core.ContentTarget
import io.github.falcononrails.cue.core.ExecutionRoute
import io.github.falcononrails.cue.core.ExecutionStep
import io.github.falcononrails.cue.core.FastPathRouter
import io.github.falcononrails.cue.core.ListQuestion
import io.github.falcononrails.cue.core.Location
import io.github.falcononrails.cue.core.PointLocator
import io.github.falcononrails.cue.core.PointStyle
import io.github.falcononrails.cue.core.SafetyGuard
import io.github.falcononrails.cue.core.SafetyVerdict
import io.github.falcononrails.cue.core.ScreenTasks
import io.github.falcononrails.cue.core.SpokenTask
import io.github.falcononrails.cue.core.ThemeMode
import io.github.falcononrails.cue.core.UiSnapshot
import io.github.falcononrails.cue.core.awaitQuietWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AgentOrchestrator private constructor(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val appIndex = AppLauncherIndex(context)
    private val accountDialog = ScreenTasks.AccountDialog()
    private val media = AndroidMedia(context)
    private val screenText = ScreenTextLocator()
    val downloadManager = ModelDownloadManager(context)
    val visionEngine = LiteRtVisionEngine(context)
    val speechEngine = LocalSpeechEngine(context)

    private val _uiState = MutableStateFlow(loadInitialUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    private val _installedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val installedModelIds: StateFlow<Set<String>> = _installedModelIds.asStateFlow()

    private var activeJob: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            refreshInstalledModels()
            // Loading launcher labels can take hundreds of milliseconds on the first request.
            appIndex.getApps()
        }
        scope.launch {
            _uiState.collect { state ->
                CueAccessibilityService.getInstance()?.updateOverlayState(state)
            }
        }
        // Load speech and vision independently so neither waits for the other.
        scope.launch {
            val sttLabel = speechEngine.ensureLoaded(_uiState.value.activeSttModelId)
            _uiState.update { it.copy(sttBackendLabel = sttLabel) }
        }
        scope.launch(Dispatchers.IO) {
            val vlmSpec = ModelCatalog.findAnyInstalledVlm(context, _uiState.value.activeVlmModelId)
            if (vlmSpec != null) {
                loadVlmSilently(vlmSpec)
            }
        }
    }

    fun refreshModelsAsync() {
        scope.launch(Dispatchers.IO) { refreshInstalledModels() }
    }

    private fun refreshInstalledModels() {
        val installed = ModelCatalog.all
            .filter { ModelCatalog.isInstalled(context, it) }
            .map { it.id }
            .toSet()
        _installedModelIds.value = installed
        val sttLabel = when {
            ModelCatalog.ID_PARAKEET_V3 in installed && _uiState.value.activeSttModelId == ModelCatalog.ID_PARAKEET_V3 ->
                "Parakeet TDT v3"
            ModelCatalog.ID_MOONSHINE_TINY_EN in installed && _uiState.value.activeSttModelId == ModelCatalog.ID_MOONSHINE_TINY_EN ->
                "Moonshine Tiny"
            ModelCatalog.ID_PARAKEET_V3 in installed -> "Parakeet TDT v3"
            ModelCatalog.ID_MOONSHINE_TINY_EN in installed -> "Moonshine Tiny"
            else -> "Android Offline STT"
        }
        _uiState.update { it.copy(sttBackendLabel = sttLabel) }
    }

    fun downloadModel(spec: ModelSpec) {
        if (spec.kind == ModelKind.STT_SHERPA_ARCHIVE) {
            val vad = ModelCatalog.find(ModelCatalog.ID_SILERO_VAD)
            if (vad != null && vad.id !in _installedModelIds.value) {
                downloadManager.start(scope, vad) { refreshInstalledModels() }
            }
        }
        downloadManager.start(scope, spec) {
            refreshInstalledModels()
            logStep("", ExecutionRoute.SYSTEM, "Downloaded ${spec.title}", 0L)
            activateModel(spec)
        }
    }

    fun cancelDownload(modelId: String) {
        downloadManager.cancel(modelId)
    }

    fun deleteModel(spec: ModelSpec) {
        scope.launch(Dispatchers.IO) {
            if (spec.id == _uiState.value.activeVlmModelId) {
                visionEngine.unload()
                _uiState.update { it.copy(activeBackendLabel = "Not loaded", vlmLoading = false) }
            }
            if (spec.id == _uiState.value.activeSttModelId) speechEngine.release()
            downloadManager.delete(spec)
            refreshInstalledModels()
            if (spec.id != _uiState.value.activeVlmModelId && spec.id != _uiState.value.activeSttModelId) return@launch
            if (spec.kind == ModelKind.VLM_LITERT) {
                ModelCatalog.findAnyInstalledVlm(context, "")?.let { activateModel(it) }
            } else if (spec.kind == ModelKind.STT_SHERPA_ARCHIVE) {
                val nextStt = ModelCatalog.findAnyInstalledStt(context, "")
                if (nextStt != null) {
                    activateModel(nextStt)
                } else {
                    speechEngine.ensureLoaded("")
                    refreshInstalledModels()
                }
            }
        }
    }

    fun activateModel(spec: ModelSpec) {
        when (spec.kind) {
            ModelKind.VLM_LITERT -> {
                _uiState.update { it.copy(activeVlmModelId = spec.id) }
                prefs.edit().putString(KEY_ACTIVE_VLM_ID, spec.id).apply()
                scope.launch { loadVlmSilently(spec) }
            }

            ModelKind.STT_SHERPA_ARCHIVE -> {
                _uiState.update { it.copy(activeSttModelId = spec.id) }
                prefs.edit().putString(KEY_ACTIVE_STT_ID, spec.id).apply()
                scope.launch {
                    val label = speechEngine.ensureLoaded(spec.id)
                    _uiState.update { it.copy(sttBackendLabel = label) }
                }
            }

            ModelKind.VAD_ONNX -> Unit
        }
    }

    private suspend fun loadVlmSilently(spec: ModelSpec) {
        _uiState.update { it.copy(vlmLoading = true, activeVlmModelId = spec.id) }
        val result = visionEngine.ensureLoaded(spec)
        if (spec.id != _uiState.value.activeVlmModelId) return
        if (result.isSuccess) {
            val backend = result.getOrThrow()
            _uiState.update { it.copy(vlmLoading = false, activeBackendLabel = backend, lastError = "") }
            logStep("", ExecutionRoute.SYSTEM, "${spec.title} ready on $backend", 0L)
        } else {
            val err = if (spec.tensor != null) "Couldn't load the NPU model. Try Gemma 4 E2B under Other models."
                else "Couldn't load this model. Check the download and available memory."
            _uiState.update { it.copy(vlmLoading = false, activeBackendLabel = "Load failed", lastError = err) }
        }
    }

    fun setOverlayVisible(visible: Boolean) {
        _uiState.update { it.copy(overlayVisible = visible) }
        prefs.edit().putBoolean(KEY_OVERLAY_VISIBLE, visible).apply()
        CueAccessibilityService.getInstance()?.setOverlayVisible(visible)
    }

    fun clearAnswer() {
        _uiState.update {
            it.copy(
                activeAnswer = "",
                status = if (it.status == AgentStatus.BLOCKED) AgentStatus.IDLE else it.status,
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
    }

    fun setPureBlack(enabled: Boolean) {
        _uiState.update { it.copy(pureBlack = enabled) }
        prefs.edit().putBoolean(KEY_PURE_BLACK, enabled).apply()
    }

    @Synchronized
    fun toggleVoiceCapture() {
        if (activeJob?.isActive == true) {
            stopNow()
            return
        }
        val previous = activeJob
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            ensureActive()
            try {
                while (isActive) {
                    _uiState.update { it.copy(status = AgentStatus.LISTENING, statusMessage = "Listening…") }
                    val started = SystemClock.elapsedRealtime()
                    val stt = speechEngine.listenOnce(
                        preferredSttId = _uiState.value.activeSttModelId,
                        onPartialState = { msg ->
                            if (isActive) _uiState.update {
                                it.copy(
                                    status = if (msg.startsWith("Transcribing")) AgentStatus.TRANSCRIBING else it.status,
                                    statusMessage = msg,
                                )
                            }
                        },
                    )
                    ensureActive()
                    _uiState.update { it.copy(sttBackendLabel = stt.engineLabel) }
                    if (stt.text.isBlank()) {
                        // Avoid a tight retry loop if the platform returns an immediate no-match.
                        if (SystemClock.elapsedRealtime() - started < 250L) delay(250L)
                        continue
                    }
                    processCommand(stt.text, sttLatencyMs = stt.latencyMs)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                ensureActive()
                _uiState.update {
                    it.copy(
                        listeningSessionActive = false,
                        status = AgentStatus.ERROR,
                        lastError = e.message ?: "Voice session error",
                        statusMessage = "Voice session stopped",
                        countdownRemainingMs = 0L,
                        pendingSendLabel = "",
                    )
                }
            }
        }
        activeJob = job
        _uiState.update {
            it.copy(
                listeningSessionActive = true, status = AgentStatus.LISTENING, transcript = "",
                activeAnswer = "", statusMessage = "Listening…", lastError = "",
            )
        }
        job.start()
    }

    @Synchronized
    fun stopNow(reason: String = "Stopped") {
        activeJob?.cancel()
        accountDialog.clear()
        visionEngine.cancelActiveInference()
        _uiState.update {
            it.copy(
                listeningSessionActive = false,
                status = AgentStatus.IDLE,
                statusMessage = reason,
                countdownRemainingMs = 0L,
                pendingSendLabel = "",
            )
        }
    }

    private suspend fun processCommand(transcript: String, sttLatencyMs: Long?) {
        val startMs = SystemClock.elapsedRealtime()
        _uiState.update {
            it.copy(
                transcript = transcript,
                activeAnswer = "",
                status = AgentStatus.FAST_PATH,
                statusMessage = "Acting…",
                lastError = "",
            )
        }

        val service = CueAccessibilityService.getInstance()
        var captured: UiSnapshot? = null
        fun screen() = captured ?: (service?.captureUiSnapshot() ?: EMPTY_SCREEN).also { captured = it }
        val task = SpokenTask.parse(transcript, ::screen, appIndex::getApps, accountDialog::matches)
        if (task !is SpokenTask.Accounts) accountDialog.clear()
        var routed = when {
            task == null -> FastPathRouter.route(transcript, ::screen, appIndex::getApps)
            task is SpokenTask.Transport -> AgentAction.Answer(media.transport(task.key))
            service == null -> AgentAction.Answer("Enable Cue Accessibility to control apps.")
            else -> {
                val runner = ScreenTasks(service::captureUiSnapshot, accountDialog,
                    readPicker = service::pickerRows, playing = media::playing,
                    request = AndroidMedia(service)::request,
                ) { action, current ->
                    when (action) {
                        is AgentAction.LaunchApp -> appIndex.launch(action.packageName, service)
                        is AgentAction.TapNode -> service.executeTapNode(action.nodeId, current)
                        is AgentAction.Scroll -> service.executeScroll(action, current)
                        is AgentAction.HighlightCoordinate -> service.showHighlightNormalized(action.normX, action.normY)
                        is AgentAction.TypeText -> service.executeTypeText(action.text, action.nodeId, current, action.submit)
                        else -> false
                    }
                }
                AgentAction.Answer(runner.run(task, transcript, screen()))
            }
        }
        currentCoroutineContext().ensureActive()
        if (routed == AgentAction.Stop) {
            stopNow("Stopped by voice")
            return
        }
        val instantAnswer = when (routed) {
            is AgentAction.Answer -> routed.text
            is AgentAction.SystemQuery -> DeviceInfoHelper.resolve(context, routed.kind)
            else -> null
        }
        if (instantAnswer != null) {
            val answer = instantAnswer
            val elapsed = SystemClock.elapsedRealtime() - startMs
            Log.i("Cue", "FastPath answer in ${elapsed}ms")
            _uiState.update {
                it.copy(
                    status = AgentStatus.IDLE,
                    activeAnswer = answer,
                    lastActionTitle = answer,
                    lastActionMeta = "instant · $elapsed ms",
                    statusMessage = answer,
                )
            }
            logStep(transcript, ExecutionRoute.FAST_PATH, answer, elapsed, sttLatencyMs, "instant")
            return
        }
        val initial = captured
        if (routed is AgentAction.EscalateToVision && service != null && initial != null) {
            val request = FastPathRouter.pointRequest(transcript)
            if (request != null) {
                _uiState.update { it.copy(status = AgentStatus.THINKING, statusMessage = "Looking for ${request.subject}") }
                val location = PointLocator(AndroidPointHost(service)).locate(request, initial)
                currentCoroutineContext().ensureActive()
                when (location) {
                    is Location.Found -> {
                        captured = location.screen
                        val content = if (request.showContent && location.screen.packageName == initial.packageName)
                            ContentTarget.resolve(request.subject, location.screen) else null
                        routed = content ?: AgentAction.HighlightNode(location.node.id, location.node.displayLabel())
                    }
                    is Location.CheckImage -> {
                        captured = location.screen
                        if (request.visibleOnly && request.style != PointStyle.AUTO) {
                            val label = screenText.find(service, location.screen, request.subject)
                            if (label != null) {
                                captured = location.screen.copy(nodes = listOf(label))
                                routed = AgentAction.HighlightNode(label.id, request.subject)
                            }
                        }
                    }
                    is Location.Miss -> {
                        val elapsed = SystemClock.elapsedRealtime() - startMs
                        _uiState.update { it.copy(
                            status = AgentStatus.IDLE, activeAnswer = location.message, statusMessage = location.message,
                            lastActionTitle = location.message, lastActionMeta = "$elapsed ms",
                        ) }
                        logStep(transcript, ExecutionRoute.FAST_PATH, location.message, elapsed, sttLatencyMs)
                        return
                    }
                }
            }
        }
        if (routed !is AgentAction.EscalateToVision) {
            when (
                executeWithSafety(
                    action = routed,
                    snapshot = captured ?: EMPTY_SCREEN,
                    service = service,
                    userCommand = transcript,
                    route = ExecutionRoute.FAST_PATH,
                    startMs = startMs,
                    sttLatencyMs = sttLatencyMs,
                )
            ) {
                ExecutionOutcome.EXECUTED -> {
                    val elapsed = SystemClock.elapsedRealtime() - startMs
                    val kind = when (routed) {
                        is AgentAction.TapNode -> "tap node=${routed.nodeId}"
                        is AgentAction.HighlightNode -> "highlight node=${routed.nodeId}"
                        is AgentAction.Scroll -> "scroll ${routed.direction}"
                        is AgentAction.LaunchApp -> "launch"
                        else -> "action"
                    }
                    Log.i("Cue", "FastPath $kind in ${elapsed}ms")
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.IDLE,
                            statusMessage = "Done",
                            lastActionTitle = describeAction(routed),
                            lastActionMeta = "instant · $elapsed ms",
                        )
                    }
                    return
                }
                ExecutionOutcome.BLOCKED, ExecutionOutcome.CANCELLED -> return
                ExecutionOutcome.FAILED -> {
                    showActionFailure()
                    return
                }
            }
        }

        runVisionLoop(
            goal = transcript,
            service = service,
            sttLatencyMs = sttLatencyMs,
            overallStartMs = startMs,
            initialScreen = captured,
        )
    }

    private suspend fun runVisionLoop(
        goal: String,
        service: CueAccessibilityService?,
        sttLatencyMs: Long?,
        overallStartMs: Long,
        initialScreen: UiSnapshot?,
    ) {
        if (service == null) {
            val msg = "Enable Cue Accessibility service."
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, statusMessage = msg) }
            return
        }

        val vlmSpec = ModelCatalog.findAnyInstalledVlm(context, _uiState.value.activeVlmModelId)
        if (vlmSpec == null) {
            val msg = "Download a vision model in Models to read the screen."
            _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, statusMessage = msg) }
            logStep(goal, ExecutionRoute.VISION, "VLM missing", SystemClock.elapsedRealtime() - overallStartMs, sttLatencyMs, msg)
            return
        }

        val point = FastPathRouter.pointRequest(goal)
        val visualQa = point == null && FastPathRouter.isVisualQuestionCommand(goal)
        val multiStep = !visualQa && point == null && FastPathRouter.isMultiStepGoal(goal)
        var firstScreen = initialScreen ?: service.captureUiSnapshot()
        var canSearch = point == null && !multiStep && !ListQuestion.visibleOnly(goal)
        if (visualQa && ListQuestion.eligible(goal, firstScreen)) {
            _uiState.update { it.copy(status = AgentStatus.THINKING, statusMessage = "Checking the list…") }
            val direct = ListQuestion.namedSubject(goal)
            val name = direct ?: visionEngine.identifyListItem(vlmSpec, goal)
                .getOrNull()?.let { ListQuestion.suggestedSubject(it.rawText, goal) }
            if (name != null) {
                val host = AndroidPointHost(service)
                // Inference can outlive the original window. Revalidate it before scrolling.
                val current = if (direct == null) host.capture() else firstScreen
                if (current.packageName != firstScreen.packageName || current.windowId != firstScreen.windowId) {
                    showActionFailure()
                    return
                }
                val location = PointLocator(host).lookThroughList(current) { ListQuestion.find(name, it) }
                currentCoroutineContext().ensureActive()
                when (location) {
                    is Location.Found -> {
                        canSearch = false
                        firstScreen = location.screen
                        val evidence = ListQuestion.evidence(location)
                        Log.i("Cue", "List lookup matched node=${location.node.id} grouped=${evidence != null}")
                        if (evidence != null) {
                            val result = visionEngine.answerFromRow(vlmSpec, goal, evidence).getOrNull()
                            currentCoroutineContext().ensureActive()
                            val answer = result?.let { ActionParser.forGoal(it.rawText, true, false) } as? AgentAction.Answer
                            if (answer != null && !answer.text.startsWith("UNKNOWN", true)) {
                                service.showHighlightNode(location.node.id, location.screen)
                                showAnswer(goal, answer.text, result.backendLabel, SystemClock.elapsedRealtime() - overallStartMs, sttLatencyMs)
                                return
                            }
                        }
                    }
                    is Location.CheckImage -> {
                        firstScreen = location.screen
                        Log.i("Cue", "List lookup missed")
                        val add = ListQuestion.addControl(firstScreen)
                        if (add != null && AppSearch.control(firstScreen) == null) {
                            service.showHighlightNode(add.id, firstScreen)
                            val message = "I didn't find $name in the list. Try “${add.displayLabel()}”."
                            showAnswer(goal, message, "List", SystemClock.elapsedRealtime() - overallStartMs, sttLatencyMs)
                            return
                        }
                    }
                    is Location.Miss -> {
                        showAnswer(goal, location.message, "List", SystemClock.elapsedRealtime() - overallStartMs, sttLatencyMs)
                        return
                    }
                }
            }
        }
        if (canSearch && (visualQa || FastPathRouter.isUnresolvedPhrase(goal)) &&
            tryAppSearch(goal, firstScreen, service, vlmSpec, overallStartMs, sttLatencyMs)
        ) return
        if (!visualQa && point == null && FastPathRouter.isUnresolvedPhrase(goal)) {
            showAnswer(goal, "I didn't catch that. What should I open or look for?", "Cue",
                SystemClock.elapsedRealtime() - overallStartMs, sttLatencyMs)
            return
        }
        val stepHistory = mutableListOf<String>()
        val maxSteps = when {
            visualQa -> 1
            multiStep -> 4
            else -> 2
        }
        var lastActionDesc: String? = null

        for (stepIdx in 1..maxSteps) {
            currentCoroutineContext().ensureActive()

            _uiState.update {
                it.copy(
                    status = AgentStatus.THINKING,
                    statusMessage = "Thinking…",
                )
            }

            val stepStart = SystemClock.elapsedRealtime()
            val snapshot = when {
                visualQa -> EMPTY_SCREEN
                stepIdx == 1 -> firstScreen
                else -> service.captureUiSnapshot()
            }
            val bitmap = service.captureScreenshotBitmap()
            if (bitmap == null) {
                val msg = "Screen capture blocked on this screen."
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = msg, statusMessage = msg) }
                return
            }

            val jpegBytes = try {
                SetOfMarkAnnotator.annotateToJpeg(bitmap, snapshot, drawBadges = !visualQa)
            } finally {
                bitmap.recycle()
            }

            val uiSummary = if (visualQa) "" else snapshot.toCompactPromptString(maxNodes = 35)
            val contentIds = if (point?.showContent == true) ContentTarget.choices(point.subject, snapshot) else emptySet()
            val instruction = when {
                point == null -> goal
                contentIds.isNotEmpty() -> "$goal. To reveal requested content, tap its matching tab, preview or section " +
                    "using only these IDs: $contentIds. To indicate a control, circle it. If unsure, point or answer."
                else -> "Circle the visible ${point.target}. If absent, answer that it isn't visible."
            }
            val result = visionEngine.analyzeScreenAndDecide(
                spec = vlmSpec,
                goal = instruction,
                screenshotJpeg = jpegBytes,
                uiTreeSummary = uiSummary,
                stepHistory = stepHistory,
                isVisualQa = visualQa,
            )

            currentCoroutineContext().ensureActive()

            if (result.isFailure) {
                val err = result.exceptionOrNull()?.message ?: "Vision inference failed"
                _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = err, statusMessage = "Could not read the screen") }
                logStep(goal, ExecutionRoute.VISION, "Inference error", SystemClock.elapsedRealtime() - stepStart, sttLatencyMs, err)
                return
            }

            val visionRes = result.getOrThrow()
            _uiState.update { it.copy(activeBackendLabel = visionRes.backendLabel) }

            val parsed = ActionParser.forGoal(visionRes.rawText, visualQa, point != null, contentIds)
            val action = when (parsed) {
                is AgentAction.TapNode -> parsed.copy(label = snapshot.findNodeById(parsed.nodeId)?.displayLabel().orEmpty())
                is AgentAction.HighlightNode -> parsed.copy(label = snapshot.findNodeById(parsed.nodeId)?.displayLabel().orEmpty())
                else -> parsed
            }
            when (action) {
                is AgentAction.Answer -> {
                    showAnswer(goal, action.text, visionRes.backendLabel, visionRes.latencyMs, sttLatencyMs.takeIf { stepIdx == 1 })
                    return
                }

                is AgentAction.Done -> {
                    _uiState.update {
                        it.copy(
                            status = AgentStatus.IDLE,
                            activeAnswer = action.summary,
                            lastActionTitle = action.summary.take(44),
                            lastActionMeta = "${visionRes.backendLabel} · ${visionRes.latencyMs} ms",
                        )
                    }
                    logStep(goal, ExecutionRoute.VISION, action.summary, visionRes.latencyMs, if (stepIdx == 1) sttLatencyMs else null, visionRes.backendLabel)
                    return
                }

                is AgentAction.Wait -> {
                    stepHistory.add("Waited ${action.ms}ms")
                    delay(action.ms)
                }

                else -> {
                    val desc = describeAction(action)
                    if (desc == lastActionDesc) {
                        _uiState.update { it.copy(status = AgentStatus.IDLE, statusMessage = desc) }
                        return
                    }
                    lastActionDesc = desc
                    val outcome = executeWithSafety(
                        action = action,
                        snapshot = snapshot,
                        service = service,
                        userCommand = goal,
                        route = ExecutionRoute.VISION,
                        startMs = stepStart,
                        sttLatencyMs = if (stepIdx == 1) sttLatencyMs else null,
                    )
                    if (outcome == ExecutionOutcome.BLOCKED || outcome == ExecutionOutcome.CANCELLED) {
                        return
                    }
                    if (outcome == ExecutionOutcome.EXECUTED && !multiStep) {
                        _uiState.update {
                            it.copy(
                                status = AgentStatus.IDLE,
                                lastActionTitle = desc,
                                lastActionMeta = "${visionRes.backendLabel} · ${visionRes.latencyMs} ms",
                            )
                        }
                        return
                    }
                    if (outcome == ExecutionOutcome.FAILED) {
                        showActionFailure()
                        return
                    }
                    stepHistory.add(desc)
                    if (stepIdx < maxSteps) delay(300L)
                }
            }
        }

        val message = "I reached the step limit. Check the screen before continuing."
        _uiState.update { it.copy(status = AgentStatus.IDLE, statusMessage = message, activeAnswer = message) }
    }

    private fun showAnswer(goal: String, answer: String, backend: String, elapsed: Long, stt: Long?) {
        _uiState.update { it.copy(
            status = AgentStatus.IDLE,
            activeAnswer = answer,
            lastActionTitle = answer.take(44),
            lastActionMeta = "$backend · $elapsed ms",
            statusMessage = answer,
        ) }
        logStep(goal, ExecutionRoute.VISION, answer.take(80), elapsed, stt, backend)
    }

    private suspend fun tryAppSearch(
        goal: String,
        screen: UiSnapshot,
        service: CueAccessibilityService,
        spec: ModelSpec,
        startMs: Long,
        sttLatencyMs: Long?,
    ): Boolean {
        if (AppSearch.control(screen) == null) return false
        _uiState.update { it.copy(status = AgentStatus.THINKING, statusMessage = "Thinking…") }
        val decision = visionEngine.classifySearch(spec, goal).getOrNull() ?: return false
        val query = AppSearch.spokenQuery(decision.rawText, goal) ?: return false
        currentCoroutineContext().ensureActive()
        val fresh = service.captureUiSnapshot()
        val searched = AppSearch.sameControl(screen, fresh) &&
            AppSearch.run(query, goal, fresh, service::captureUiSnapshot) { action, current ->
                when (action) {
                    is AgentAction.TapNode -> service.executeTapNode(action.nodeId, current)
                    is AgentAction.TypeText -> service.executeTypeText(action.text, action.nodeId, current, action.submit)
                    else -> false
                }
            }
        currentCoroutineContext().ensureActive()
        val elapsed = SystemClock.elapsedRealtime() - startMs
        val message = if (searched) "Searched for $query" else "I couldn't search here. Open the search box and try again."
        _uiState.update {
            it.copy(
                status = AgentStatus.IDLE,
                activeAnswer = if (searched) "" else message,
                statusMessage = message,
                lastActionTitle = message,
                lastActionMeta = "${decision.backendLabel} · $elapsed ms",
            )
        }
        logStep(goal, ExecutionRoute.VISION, message, elapsed, sttLatencyMs, decision.backendLabel)
        return true
    }

    private fun showActionFailure() {
        val message = "Couldn't perform that action. Check the screen and try again."
        _uiState.update { it.copy(status = AgentStatus.ERROR, lastError = message, activeAnswer = message) }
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
        service: CueAccessibilityService?,
        userCommand: String,
        route: ExecutionRoute,
        startMs: Long,
        sttLatencyMs: Long?,
    ): ExecutionOutcome {
        currentCoroutineContext().ensureActive()
        // Resolve model-provided app names before checking the actual label and package.
        val resolved = if (action is AgentAction.LaunchApp && action.packageName.isBlank()) {
            val app = FastPathRouter.resolveApp(action.appName, appIndex.getApps()) ?: return ExecutionOutcome.FAILED
            AgentAction.LaunchApp(app.label, app.packageName)
        } else action

        val safety = SafetyGuard.evaluate(resolved, snapshot, userCommand)
        if (safety.verdict == SafetyVerdict.BLOCK_PAYMENT) {
            when (action) {
                is AgentAction.TapNode -> service?.showBlockedFeedback(action.nodeId, null, null, snapshot)
                is AgentAction.TapCoordinate -> service?.showBlockedFeedback(null, action.normX, action.normY, snapshot)
                else -> service?.showBlockedFeedback(null, null, null, snapshot)
            }
            val latency = SystemClock.elapsedRealtime() - startMs
            _uiState.update {
                it.copy(
                    status = AgentStatus.BLOCKED,
                    statusMessage = safety.reason,
                    activeAnswer = safety.reason,
                    lastActionTitle = "Action blocked",
                    lastActionMeta = safety.targetLabel,
                )
            }
            logStep(userCommand, ExecutionRoute.SAFETY, "Blocked: ${safety.targetLabel}", latency, sttLatencyMs, safety.reason)
            return ExecutionOutcome.BLOCKED
        }

        if (safety.verdict == SafetyVerdict.CONFIRM_BEFORE_ACTION) {
            val allowed = runInterruptibleCountdown(safety.targetLabel, SEND_COUNTDOWN_MS)
            if (!allowed) {
                logStep(userCommand, ExecutionRoute.SAFETY, "Cancelled: ${safety.targetLabel}", SystemClock.elapsedRealtime() - startMs, sttLatencyMs)
                return ExecutionOutcome.CANCELLED
            }
        }

        currentCoroutineContext().ensureActive()
        val ok = when (val action = resolved) {
            is AgentAction.LaunchApp -> appIndex.launch(action.packageName, service ?: context)

            is AgentAction.Navigate -> service?.executeGlobalNavigation(action.target) == true
            is AgentAction.Scroll -> service?.executeScroll(action) == true
            is AgentAction.TapNode -> service?.executeTapNode(action.nodeId, snapshot) == true
            is AgentAction.TapCoordinate -> service?.executeTapNormalized(action.normX, action.normY, snapshot) == true
            is AgentAction.HighlightNode -> service?.showHighlightNode(
                action.nodeId, snapshot, FastPathRouter.pointRequest(userCommand)?.style ?: PointStyle.AUTO,
            ) == true
            is AgentAction.HighlightCoordinate -> service?.showHighlightNormalized(action.normX, action.normY) == true
            is AgentAction.SetAlarm -> launchAlarmIntent(action, service)
            is AgentAction.SetTimer -> launchTimerIntent(action, service)
            is AgentAction.TypeText -> service?.executeTypeText(action.text, action.nodeId, snapshot, action.submit) == true
            else -> false
        }

        currentCoroutineContext().ensureActive()
        val latency = SystemClock.elapsedRealtime() - startMs
        if (ok) {
            logStep(
                userCommand,
                route,
                describeAction(resolved),
                latency,
                sttLatencyMs,
                if (route == ExecutionRoute.FAST_PATH) "instant" else _uiState.value.activeBackendLabel,
            )
        }
        return if (ok) ExecutionOutcome.EXECUTED else ExecutionOutcome.FAILED
    }

    private suspend fun runInterruptibleCountdown(targetLabel: String, totalMs: Long): Boolean {
        val quiet = awaitQuietWindow(
            durationMs = totalMs,
            listen = { ready, speech ->
                speechEngine.listenOnce(
                    preferredSttId = _uiState.value.activeSttModelId,
                    maxDurationMs = totalMs + 2_000L,
                    onReady = ready,
                    onSpeech = speech,
                )
            },
            onTick = { remaining ->
                _uiState.update {
                    it.copy(
                        status = AgentStatus.COUNTDOWN,
                        pendingSendLabel = targetLabel,
                        countdownTotalMs = totalMs,
                        countdownRemainingMs = remaining,
                        statusMessage = "Speak or tap stop to cancel",
                    )
                }
            },
        )
        if (!quiet) {
            stopNow("Cancelled")
            return false
        }
        _uiState.update { it.copy(countdownRemainingMs = 0L, pendingSendLabel = "") }
        return true
    }

    private fun launchAlarmIntent(action: AgentAction.SetAlarm, service: CueAccessibilityService?): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (action.hour != null) putExtra(AlarmClock.EXTRA_HOUR, action.hour)
            if (action.minute != null) putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
            if (action.label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, action.label)
        }
        val host = service ?: context
        return try {
            host.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w("Cue", "Alarm intent unavailable")
            val clockPkg = appIndex.findBestPackageByName("clock")
            if (!clockPkg.isNullOrBlank()) appIndex.launch(clockPkg, host) else false
        }
    }

    private fun launchTimerIntent(action: AgentAction.SetTimer, service: CueAccessibilityService?): Boolean {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (action.seconds != null) putExtra(AlarmClock.EXTRA_LENGTH, action.seconds)
            if (action.label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, action.label)
        }
        val host = service ?: context
        return try {
            host.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w("Cue", "Timer intent unavailable")
            val clockPkg = appIndex.findBestPackageByName("clock")
            if (!clockPkg.isNullOrBlank()) appIndex.launch(clockPkg, host) else false
        }
    }

    private fun describeAction(action: AgentAction): String = when (action) {
        is AgentAction.TapNode -> "Tapped ${action.label.ifBlank { "#${action.nodeId}" }}"
        is AgentAction.TapCoordinate -> action.reason.ifBlank { "Tapped screen" }
        is AgentAction.HighlightNode -> "Highlighted ${action.label.ifBlank { "#${action.nodeId}" }}"
        is AgentAction.HighlightCoordinate -> action.reason.ifBlank { "Circled on screen" }
        is AgentAction.SetAlarm -> {
            if (action.hour != null && action.minute != null) {
                "Alarm ${String.format(java.util.Locale.US, "%d:%02d", action.hour, action.minute)}"
            } else {
                "Opened alarm"
            }
        }
        is AgentAction.SetTimer -> {
            if (action.seconds != null) "Timer ${action.seconds}s" else "Opened timer"
        }
        is AgentAction.TypeText -> if (action.submit) "Submitted text" else "Typed text"
        is AgentAction.Scroll -> if (action.advanceList) "Scrolled for more" else "Scrolled ${action.direction.name.lowercase()}"
        is AgentAction.Navigate -> "Went ${action.target.name.lowercase()}"
        is AgentAction.LaunchApp -> "Opened ${action.appName}"
        is AgentAction.SystemQuery -> when (action.kind) {
            io.github.falcononrails.cue.core.SystemQueryKind.ANDROID_VERSION -> "Checked Android version"
            io.github.falcononrails.cue.core.SystemQueryKind.BATTERY -> "Checked battery"
            io.github.falcononrails.cue.core.SystemQueryKind.TIME -> "Checked time"
            io.github.falcononrails.cue.core.SystemQueryKind.DATE -> "Checked date"
        }
        is AgentAction.Answer -> action.text
        is AgentAction.Done -> action.summary
        is AgentAction.Wait -> "Waited ${action.ms}ms"
        is AgentAction.Blocked -> "Blocked: ${action.reason}"
        is AgentAction.EscalateToVision -> action.reason
        is AgentAction.Stop -> "Stopped"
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
        _uiState.update { it.copy(history = (listOf(step) + it.history).take(25)) }
    }

    private fun loadInitialUiState(): AgentUiState {
        val savedTheme = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
        val themeMode = ThemeMode.entries.firstOrNull { it.name == savedTheme } ?: ThemeMode.SYSTEM
        return AgentUiState(
            overlayVisible = prefs.getBoolean(KEY_OVERLAY_VISIBLE, true),
            activeVlmModelId = prefs.getString(KEY_ACTIVE_VLM_ID, null)
                ?.takeIf { id -> ModelCatalog.visibleVlmModels.any { it.id == id } } ?: ModelCatalog.defaultVision.id,
            activeSttModelId = prefs.getString(KEY_ACTIVE_STT_ID, ModelCatalog.ID_PARAKEET_V3)
                ?: ModelCatalog.ID_PARAKEET_V3,
            themeMode = themeMode,
            pureBlack = prefs.getBoolean(KEY_PURE_BLACK, false),
        )
    }

    companion object {
        private val EMPTY_SCREEN = UiSnapshot("", 1, 1, emptyList())
        private const val PREFS_NAME = "cue_prefs"
        private const val KEY_OVERLAY_VISIBLE = "overlay_visible"
        private const val KEY_ACTIVE_VLM_ID = "active_vlm_id"
        private const val KEY_ACTIVE_STT_ID = "active_stt_id"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_PURE_BLACK = "pure_black"
        private const val SEND_COUNTDOWN_MS = 2500L

        @Volatile
        private var instance: AgentOrchestrator? = null

        fun getInstance(context: Context): AgentOrchestrator =
            instance ?: synchronized(this) {
                instance ?: AgentOrchestrator(context.applicationContext).also { instance = it }
            }
    }
}
