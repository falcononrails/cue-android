package com.skydive.pixel.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skydive.pixel.ai.DownloadProgress
import com.skydive.pixel.ai.ModelCatalog
import com.skydive.pixel.ai.ModelKind
import com.skydive.pixel.ai.ModelSpec
import com.skydive.pixel.core.AgentStatus
import com.skydive.pixel.core.AgentUiState
import com.skydive.pixel.core.ExecutionRoute
import com.skydive.pixel.core.ExecutionStep
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MainScreen(
    uiState: AgentUiState,
    installedModelIds: Set<String>,
    downloads: Map<String, DownloadProgress>,
    accessibilityEnabled: Boolean,
    micGranted: Boolean,
    notificationsGranted: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onMicClick: () -> Unit,
    onStopClick: () -> Unit,
    onSubmitCommand: (String) -> Unit,
    onDownloadModel: (ModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (ModelSpec) -> Unit,
    onPreloadVlm: (ModelSpec) -> Unit,
    onUnloadVlm: () -> Unit,
    onSelectVlm: (String) -> Unit,
    onSelectStt: (String) -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onToggleThinking: (Boolean) -> Unit,
    onChangeCountdownMs: (Long) -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = ObsidianBg,
        bottomBar = {
            NavigationBar(containerColor = CardSurface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Mic, contentDescription = null) },
                    label = { Text("Agent") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Memory, contentDescription = null) },
                    label = { Text("Models") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            HeaderBar(uiState = uiState)
            Spacer(Modifier.height(10.dp))

            when (selectedTab) {
                0 -> AgentTab(
                    uiState = uiState,
                    accessibilityEnabled = accessibilityEnabled,
                    micGranted = micGranted,
                    notificationsGranted = notificationsGranted,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onRequestMic = onRequestMic,
                    onRequestNotifications = onRequestNotifications,
                    onToggleOverlay = onToggleOverlay,
                    onMicClick = onMicClick,
                    onStopClick = onStopClick,
                    onSubmitCommand = onSubmitCommand,
                )

                1 -> ModelsTab(
                    uiState = uiState,
                    installedModelIds = installedModelIds,
                    downloads = downloads,
                    onDownloadModel = onDownloadModel,
                    onCancelDownload = onCancelDownload,
                    onDeleteModel = onDeleteModel,
                    onPreloadVlm = onPreloadVlm,
                    onUnloadVlm = onUnloadVlm,
                    onSelectVlm = onSelectVlm,
                    onSelectStt = onSelectStt,
                )

                else -> SettingsTab(
                    uiState = uiState,
                    onToggleOverlay = onToggleOverlay,
                    onToggleAutoSpeak = onToggleAutoSpeak,
                    onToggleBackgroundService = onToggleBackgroundService,
                    onToggleThinking = onToggleThinking,
                    onChangeCountdownMs = onChangeCountdownMs,
                )
            }
        }
    }
}

@Composable
private fun HeaderBar(uiState: AgentUiState) {
    val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "Unknown SoC"
    Column(modifier = Modifier.padding(top = 14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "Skydive Pixel",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                )
                Text(
                    text = "${Build.MODEL} • $soc • 100% On-Device",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            StatusPill(status = uiState.status)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InfoChip(label = "VLM: ${uiState.activeBackendLabel}", color = VioletNpu)
            InfoChip(label = "STT: ${uiState.sttBackendLabel}", color = EmeraldFast)
        }
    }
}

@Composable
private fun StatusPill(status: AgentStatus) {
    val (label, color) = when (status) {
        AgentStatus.IDLE -> "IDLE" to CyanAccent
        AgentStatus.LISTENING -> "LISTENING" to CrimsonBlock
        AgentStatus.TRANSCRIBING -> "STT" to CyanAccent
        AgentStatus.FAST_PATH -> "FAST PATH" to EmeraldFast
        AgentStatus.THINKING_NPU -> "NPU" to VioletNpu
        AgentStatus.COUNTDOWN -> "CONFIRM" to AmberCountdown
        AgentStatus.SPEAKING -> "SPEAKING" to EmeraldFast
        AgentStatus.BLOCKED -> "BLOCKED" to CrimsonBlock
        AgentStatus.ERROR -> "ERROR" to CrimsonBlock
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color),
            )
            Spacer(Modifier.width(6.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = color)
        }
    }
}

@Composable
private fun InfoChip(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = CardSurface,
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f)),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            fontSize = 11.sp,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AgentTab(
    uiState: AgentUiState,
    accessibilityEnabled: Boolean,
    micGranted: Boolean,
    notificationsGranted: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onMicClick: () -> Unit,
    onStopClick: () -> Unit,
    onSubmitCommand: (String) -> Unit,
) {
    var commandText by remember { mutableStateOf("") }
    val sampleCommands = listOf(
        "Open Photos",
        "Scroll down",
        "What's the cheapest ramen on this menu?",
        "Go home",
        "Pay now",
    )

    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Quick Setup Card
        if (!accessibilityEnabled || !micGranted || !notificationsGranted) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardSurface),
                    border = BorderStroke(1.dp, CyanAccent.copy(alpha = 0.35f)),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Quick Setup", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                        SetupRow(
                            icon = Icons.Rounded.AccessibilityNew,
                            title = "Accessibility Service",
                            done = accessibilityEnabled,
                            actionLabel = "Enable",
                            onAction = onOpenAccessibilitySettings,
                        )
                        SetupRow(
                            icon = Icons.Rounded.Mic,
                            title = "Microphone Permission",
                            done = micGranted,
                            actionLabel = "Allow",
                            onAction = onRequestMic,
                        )
                        SetupRow(
                            icon = Icons.Rounded.Notifications,
                            title = "Notifications",
                            done = notificationsGranted,
                            actionLabel = "Allow",
                            onAction = onRequestNotifications,
                        )
                    }
                }
            }
        }

        // Live status / countdown / answer card
        if (uiState.status == AgentStatus.COUNTDOWN || uiState.activeAnswer.isNotBlank() || uiState.lastError.isNotBlank()) {
            item {
                val accent = when (uiState.status) {
                    AgentStatus.COUNTDOWN -> AmberCountdown
                    AgentStatus.BLOCKED, AgentStatus.ERROR -> CrimsonBlock
                    else -> CyanAccent
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.1f)),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        val headline = when (uiState.status) {
                            AgentStatus.COUNTDOWN -> "Confirm before acting: ${uiState.pendingSendLabel}"
                            AgentStatus.BLOCKED -> "Hard Safety Block"
                            AgentStatus.ERROR -> "Notice"
                            else -> "Answer"
                        }
                        Text(headline, fontWeight = FontWeight.Bold, color = accent, fontSize = 13.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when (uiState.status) {
                                AgentStatus.COUNTDOWN -> "Say \"STOP\" or press STOP before it taps (${String.format(Locale.US, "%.1fs", uiState.countdownRemainingMs / 1000f)})"
                                AgentStatus.ERROR -> uiState.lastError.ifBlank { uiState.statusMessage }
                                else -> uiState.activeAnswer.ifBlank { uiState.statusMessage }
                            },
                            color = TextPrimary,
                            fontSize = 14.sp,
                        )
                        if (uiState.status == AgentStatus.COUNTDOWN && uiState.countdownTotalMs > 0) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = {
                                    (uiState.countdownRemainingMs.toFloat() / uiState.countdownTotalMs.toFloat()).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = AmberCountdown,
                            )
                        }
                    }
                }
            }
        }

        // Voice + Text Command Bar
        item {
            Card(colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Talk or Type", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Layers, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Overlay", fontSize = 12.sp, color = TextSecondary)
                            Spacer(Modifier.width(6.dp))
                            Switch(
                                checked = uiState.overlayVisible,
                                onCheckedChange = onToggleOverlay,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = commandText,
                            onValueChange = { commandText = it },
                            placeholder = { Text("Try \"Open Maps\" or \"Read this menu\"", fontSize = 13.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (commandText.isNotBlank()) {
                                    onSubmitCommand(commandText)
                                    commandText = ""
                                }
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Send", tint = CyanAccent)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onMicClick,
                            modifier = Modifier.weight(1f).height(48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.status == AgentStatus.LISTENING) CrimsonBlock else CyanAccent,
                                contentColor = if (uiState.status == AgentStatus.LISTENING) Color.White else Color(0xFF062028),
                            ),
                        ) {
                            Icon(
                                if (uiState.status == AgentStatus.LISTENING) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                contentDescription = null,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (uiState.status == AgentStatus.LISTENING) "Stop Listening" else "Talk to Phone",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        if (uiState.status != AgentStatus.IDLE) {
                            Button(
                                onClick = onStopClick,
                                modifier = Modifier.height(48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CrimsonBlock, contentColor = Color.White),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("STOP", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(sampleCommands) { cmd ->
                            AssistChip(
                                onClick = { onSubmitCommand(cmd) },
                                label = { Text(cmd, fontSize = 12.sp) },
                            )
                        }
                    }
                }
            }
        }

        // Execution trace & safety log header
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Execution Trace", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("${uiState.history.size} events", fontSize = 12.sp, color = TextSecondary)
            }
        }

        if (uiState.history.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = EmeraldFast, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(6.dp))
                        Text("Zero Cloud • Payments Hard-Blocked", fontWeight = FontWeight.SemiBold, color = TextPrimary, fontSize = 13.sp)
                        Text(
                            "Fast commands tap the UI tree directly in ~20ms.\nVisual questions wake Gemma 4 on the Tensor G6 NPU.",
                            color = TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        } else {
            items(uiState.history) { step ->
                ExecutionStepCard(step)
            }
        }
    }
}

@Composable
private fun SetupRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    done: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (done) Icons.Rounded.CheckCircle else icon,
                contentDescription = null,
                tint = if (done) EmeraldFast else AmberCountdown,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(title, color = TextPrimary, fontSize = 13.sp)
        }
        if (done) {
            Text("Ready", color = EmeraldFast, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        } else {
            FilledTonalButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                Text(actionLabel, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ExecutionStepCard(step: ExecutionStep) {
    val (badge, color) = when (step.route) {
        ExecutionRoute.FAST_PATH -> "⚡ FAST" to EmeraldFast
        ExecutionRoute.VISION_NPU -> "🧠 NPU" to VioletNpu
        ExecutionRoute.SAFETY -> "🛡 SAFETY" to CrimsonBlock
        ExecutionRoute.SYSTEM -> "SYS" to CyanAccent
    }
    val timeStr = remember(step.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(step.timestampMs))
    }

    Card(colors = CardDefaults.cardColors(containerColor = CardSurface)) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = color.copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = badge,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = color,
                        )
                    }
                    if (step.latencyMs > 0L) {
                        Text(
                            text = "${step.latencyMs}ms" + (step.sttLatencyMs?.let { " (stt ${it}ms)" } ?: ""),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextSecondary,
                        )
                    }
                }
                Text(timeStr, fontSize = 11.sp, color = TextSecondary)
            }
            if (step.transcript.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text("“${step.transcript}”", color = CyanAccent, fontSize = 12.sp)
            }
            Spacer(Modifier.height(2.dp))
            Text(step.actionSummary, color = TextPrimary, fontSize = 13.sp)
            if (step.detail.isNotBlank()) {
                Text(step.detail, color = TextSecondary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ModelsTab(
    uiState: AgentUiState,
    installedModelIds: Set<String>,
    downloads: Map<String, DownloadProgress>,
    onDownloadModel: (ModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (ModelSpec) -> Unit,
    onPreloadVlm: (ModelSpec) -> Unit,
    onUnloadVlm: () -> Unit,
    onSelectVlm: (String) -> Unit,
    onSelectStt: (String) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                "Models are stored in /Android/data/com.skydive.pixel/files/models/ (supports in-app download or USB adb push).",
                fontSize = 12.sp,
                color = TextSecondary,
            )
        }
        items(ModelCatalog.all) { spec ->
            val installed = spec.id in installedModelIds
            val progress = downloads[spec.id]
            val isSelected = spec.id == uiState.activeVlmModelId || spec.id == uiState.activeSttModelId
            ModelCard(
                spec = spec,
                installed = installed,
                isSelected = isSelected,
                progress = progress,
                activeBackend = uiState.activeBackendLabel,
                onDownload = { onDownloadModel(spec) },
                onCancel = { onCancelDownload(spec.id) },
                onDelete = { onDeleteModel(spec) },
                onUse = {
                    if (spec.kind == ModelKind.VLM_LITERT) {
                        onSelectVlm(spec.id)
                        onPreloadVlm(spec)
                    } else if (spec.kind == ModelKind.STT_SHERPA_ARCHIVE) {
                        onSelectStt(spec.id)
                    }
                },
                onUnload = onUnloadVlm,
            )
        }
    }
}

@Composable
private fun ModelCard(
    spec: ModelSpec,
    installed: Boolean,
    isSelected: Boolean,
    progress: DownloadProgress?,
    activeBackend: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onUse: () -> Unit,
    onUnload: () -> Unit,
) {
    val accent = when {
        spec.isTensorG6Npu -> VioletNpu
        spec.kind == ModelKind.STT_SHERPA_ARCHIVE -> EmeraldFast
        else -> CyanAccent
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = if (isSelected && installed) BorderStroke(1.dp, accent.copy(alpha = 0.65f)) else null,
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(spec.title, fontWeight = FontWeight.SemiBold, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text("${spec.sizeMb} MB", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = TextSecondary)
            }
            Text(spec.subtitle, fontSize = 12.sp, color = TextSecondary)

            if (spec.recommended) {
                Surface(shape = RoundedCornerShape(6.dp), color = accent.copy(alpha = 0.14f)) {
                    Text(
                        "RECOMMENDED FOR PIXEL 11 PRO",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                    )
                }
            }

            if (progress != null && progress.error == null) {
                Spacer(Modifier.height(4.dp))
                if (progress.extracting) {
                    Text("Extracting archive…", fontSize = 12.sp, color = CyanAccent)
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = accent,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val dlMb = progress.bytesDownloaded / (1024 * 1024)
                        val totMb = (progress.totalBytes / (1024 * 1024)).coerceAtLeast(1)
                        Text("$dlMb / $totMb MB (${(progress.fraction * 100).toInt()}%)", fontSize = 11.sp, color = TextSecondary)
                        OutlinedButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                            Text("Cancel", fontSize = 11.sp)
                        }
                    }
                }
            } else {
                if (progress?.error != null) {
                    Text(progress.error, fontSize = 11.sp, color = CrimsonBlock)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!installed) {
                        Button(
                            onClick = onDownload,
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF0A0E14)),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Download", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        if (spec.kind != ModelKind.VAD_ONNX) {
                            FilledTonalButton(onClick = onUse) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (spec.kind == ModelKind.VLM_LITERT) "Load NPU" else "Use STT", fontSize = 12.sp)
                            }
                        } else {
                            Text("✓ Ready", color = EmeraldFast, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                        if (spec.kind == ModelKind.VLM_LITERT && isSelected && activeBackend != "Not loaded") {
                            OutlinedButton(onClick = onUnload) {
                                Text("Unload", fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = TextSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    uiState: AgentUiState,
    onToggleOverlay: (Boolean) -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onToggleThinking: (Boolean) -> Unit,
    onChangeCountdownMs: (Long) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = CardSurface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Agent Behavior", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    }
                    ToggleRow("Floating voice orb overlay", "Shows over any app via Accessibility overlay", uiState.overlayVisible, onToggleOverlay)
                    HorizontalDivider(color = CardElevated)
                    ToggleRow("Speak answers aloud", "Reads visual Q&A results with offline TTS", uiState.autoSpeak, onToggleAutoSpeak)
                    HorizontalDivider(color = CardElevated)
                    ToggleRow("Background mic notification", "Keeps Skydive ready from notification shade", uiState.backgroundServiceEnabled, onToggleBackgroundService)
                    HorizontalDivider(color = CardElevated)
                    ToggleRow("Gemma 4 thinking mode", "Off = fastest latency; On = deeper multi-step reasoning", uiState.thinkingEnabled, onToggleThinking)
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSurface),
                border = BorderStroke(1.dp, EmeraldFast.copy(alpha = 0.35f)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = EmeraldFast, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Safety Guardrails", fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    }
                    Text(
                        "• Payments, checkouts, purchases, subscriptions, and banking/wallet apps are ALWAYS hard-blocked (cannot be turned off).",
                        fontSize = 12.sp,
                        color = TextSecondary,
                    )
                    Text(
                        "• Send/post/publish/delete/call buttons pause for a countdown so saying \"STOP\" cancels before tapping.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Confirm-before-send countdown: ${String.format(Locale.US, "%.1fs", uiState.sendCountdownMs / 1000f)}",
                        fontSize = 13.sp,
                        color = TextPrimary,
                    )
                    Slider(
                        value = uiState.sendCountdownMs.toFloat(),
                        onValueChange = { onChangeCountdownMs(it.toLong()) },
                        valueRange = 1000f..5000f,
                        steps = 7,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextSecondary, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
