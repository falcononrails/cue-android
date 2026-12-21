package com.skydive.pixel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.skydive.pixel.ai.DownloadProgress
import com.skydive.pixel.ai.ModelCatalog
import com.skydive.pixel.ai.ModelSpec
import com.skydive.pixel.core.AgentStatus
import com.skydive.pixel.core.AgentUiState
import com.skydive.pixel.core.ExecutionRoute
import com.skydive.pixel.core.ExecutionStep
import com.skydive.pixel.core.ThemeMode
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
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMic: () -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onMicClick: () -> Unit,
    onStopClick: () -> Unit,
    onDownloadModel: (ModelSpec) -> Unit,
    onCancelDownload: (String) -> Unit,
    onDeleteModel: (ModelSpec) -> Unit,
    onActivateModel: (ModelSpec) -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onChangeThemeMode: (ThemeMode) -> Unit,
    onTogglePureBlack: (Boolean) -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val destinations = remember {
        listOf(
            NavDestination("Home", Icons.Outlined.Home, Icons.Rounded.Home),
            NavDestination("Models", Icons.Outlined.Memory, Icons.Rounded.Memory),
            NavDestination("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            TopBar(selectedTab = selectedTab, uiState = uiState)

            when (selectedTab) {
                0 -> HomeTab(
                    uiState = uiState,
                    accessibilityEnabled = accessibilityEnabled,
                    micGranted = micGranted,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onRequestMic = onRequestMic,
                    onMicClick = onMicClick,
                    onStopClick = onStopClick,
                )

                1 -> ModelsTab(
                    uiState = uiState,
                    installedModelIds = installedModelIds,
                    downloads = downloads,
                    onDownloadModel = onDownloadModel,
                    onCancelDownload = onCancelDownload,
                    onDeleteModel = onDeleteModel,
                    onActivateModel = onActivateModel,
                )

                else -> SettingsTab(
                    uiState = uiState,
                    onToggleOverlay = onToggleOverlay,
                    onToggleAutoSpeak = onToggleAutoSpeak,
                    onChangeThemeMode = onChangeThemeMode,
                    onTogglePureBlack = onTogglePureBlack,
                )
            }
        }

        FloatingPillNavBar(
            destinations = destinations,
            selectedIndex = selectedTab,
            onSelect = { selectedTab = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun TopBar(selectedTab: Int, uiState: AgentUiState) {
    val title = when (selectedTab) {
        0 -> "Skydive"
        1 -> "Models"
        else -> "Settings"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        val (label, container, content) = when (uiState.status) {
            AgentStatus.LISTENING -> Triple("Live", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            AgentStatus.THINKING_NPU -> Triple("Thinking", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            AgentStatus.FAST_PATH -> Triple("Acting", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
            AgentStatus.COUNTDOWN -> Triple("Confirm", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
            AgentStatus.BLOCKED -> Triple("Blocked", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            else -> Triple("Offline", MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusBadge(label = label, containerColor = container, contentColor = content)
    }
}

@Composable
private fun HomeTab(
    uiState: AgentUiState,
    accessibilityEnabled: Boolean,
    micGranted: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMic: () -> Unit,
    onMicClick: () -> Unit,
    onStopClick: () -> Unit,
) {
    val missingSetup = buildList {
        if (!accessibilityEnabled) add("a11y")
        if (!micGranted) add("mic")
    }
    val recent = uiState.history.take(10)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item {
            val isLive = uiState.listeningSessionActive
            val cardColor = if (isLive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
            val fgColor = if (isLive) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
            val iconBg = if (isLive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            val iconFg = if (isLive) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary

            Surface(
                shape = RoundedCornerShape(28.dp),
                color = cardColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .clickable(onClick = onMicClick),
            ) {
                Row(
                    modifier = Modifier.padding(22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(iconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isLive) Icons.Rounded.Stop else Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = iconFg,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isLive) "Listening live" else "Tap to talk",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = fgColor,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (isLive) "Say \"stop\" or tap to finish" else "Runs offline on Tensor G6",
                            style = MaterialTheme.typography.bodyMedium,
                            color = fgColor.copy(alpha = 0.8f),
                        )
                    }
                }
            }
        }

        if (uiState.status == AgentStatus.COUNTDOWN || uiState.activeAnswer.isNotBlank() || uiState.lastError.isNotBlank()) {
            item {
                Spacer(Modifier.height(10.dp))
                val isErrorOrBlock = uiState.status == AgentStatus.BLOCKED || uiState.status == AgentStatus.ERROR
                val bg = when {
                    isErrorOrBlock -> MaterialTheme.colorScheme.errorContainer
                    uiState.status == AgentStatus.COUNTDOWN -> MaterialTheme.colorScheme.tertiaryContainer
                    else -> MaterialTheme.colorScheme.secondaryContainer
                }
                val fg = when {
                    isErrorOrBlock -> MaterialTheme.colorScheme.onErrorContainer
                    uiState.status == AgentStatus.COUNTDOWN -> MaterialTheme.colorScheme.onTertiaryContainer
                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                }
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = bg,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when (uiState.status) {
                                    AgentStatus.COUNTDOWN -> "Confirm action"
                                    AgentStatus.BLOCKED -> "Payment blocked"
                                    AgentStatus.ERROR -> "Couldn't complete"
                                    else -> "Answer"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = fg,
                            )
                            if (uiState.status == AgentStatus.COUNTDOWN) {
                                Button(
                                    onClick = onStopClick,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                ) {
                                    Text("Stop")
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when (uiState.status) {
                                AgentStatus.COUNTDOWN ->
                                    "Tapping \"${uiState.pendingSendLabel}\" in ${String.format(Locale.US, "%.1fs", uiState.countdownRemainingMs / 1000f)}. Say \"stop\" to cancel."
                                AgentStatus.ERROR -> uiState.lastError.ifBlank { uiState.statusMessage }
                                else -> uiState.activeAnswer.ifBlank { uiState.statusMessage }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = fg,
                        )
                        if (uiState.status == AgentStatus.COUNTDOWN && uiState.countdownTotalMs > 0) {
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = {
                                    (uiState.countdownRemainingMs.toFloat() / uiState.countdownTotalMs.toFloat()).coerceIn(0f, 1f)
                                },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            )
                        }
                    }
                }
            }
        }

        if (missingSetup.isNotEmpty()) {
            item { SectionHeader("Setup") }
            itemsIndexed(missingSetup) { index, key ->
                if (key == "a11y") {
                    SetupItem(index, missingSetup.size, Icons.Rounded.AccessibilityNew, "Accessibility", "Read and tap the screen", onOpenAccessibilitySettings)
                } else {
                    SetupItem(index, missingSetup.size, Icons.Rounded.MicNone, "Microphone", "Local voice input", onRequestMic)
                }
            }
        }

        if (recent.isNotEmpty()) {
            item { SectionHeader("Activity") }
            itemsIndexed(recent) { index, step ->
                ActivityItem(index = index, count = recent.size, step = step)
            }
        }
    }
}

@Composable
private fun SetupItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    subtitle: String,
    onAction: () -> Unit,
) {
    ConnectedCardItem(index = index, count = count, onClick = onAction) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                Text("Allow")
            }
        }
    }
}

@Composable
private fun ActivityItem(index: Int, count: Int, step: ExecutionStep) {
    val timeStr = remember(step.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(step.timestampMs))
    }
    val icon = when (step.route) {
        ExecutionRoute.FAST_PATH -> Icons.Rounded.AutoAwesome
        ExecutionRoute.VISION_NPU -> Icons.Rounded.Psychology
        ExecutionRoute.SAFETY -> Icons.Rounded.Shield
        ExecutionRoute.SYSTEM -> Icons.Rounded.CheckCircle
    }
    val iconTint = when (step.route) {
        ExecutionRoute.SAFETY -> MaterialTheme.colorScheme.error
        ExecutionRoute.VISION_NPU -> MaterialTheme.colorScheme.tertiary
        ExecutionRoute.FAST_PATH -> MaterialTheme.colorScheme.primary
        ExecutionRoute.SYSTEM -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    ConnectedCardItem(index = index, count = count) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (step.transcript.isNotBlank()) {
                    Text(
                        text = step.transcript,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = step.actionSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (step.latencyMs > 0L) "${step.latencyMs} ms" else timeStr,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    onActivateModel: (ModelSpec) -> Unit,
) {
    val primaryVlmIds = remember { setOf(ModelCatalog.ID_GEMMA4_E2B_G6) }
    val primarySttIds = remember { setOf(ModelCatalog.ID_PARAKEET_V3) }
    val vlmModels = remember { ModelCatalog.visibleVlmModels.filter { it.id in primaryVlmIds } }
    val sttModels = remember { ModelCatalog.visibleSttModels.filter { it.id in primarySttIds } }
    val otherModels = remember {
        (ModelCatalog.visibleVlmModels + ModelCatalog.visibleSttModels)
            .filter { it.id !in primaryVlmIds && it.id !in primarySttIds }
    }
    val hasOtherInstalledOrActive = otherModels.any { spec ->
        spec.id in installedModelIds || (downloads[spec.id] != null && downloads[spec.id]?.error == null)
    }
    var otherExpanded by remember(hasOtherInstalledOrActive) {
        mutableStateOf(hasOtherInstalledOrActive)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item { SectionHeader("Vision") }
        itemsIndexed(vlmModels) { index, spec ->
            ModelRow(
                index = index,
                count = vlmModels.size,
                spec = spec,
                installed = spec.id in installedModelIds,
                active = spec.id == uiState.activeVlmModelId && spec.id in installedModelIds,
                loading = spec.id == uiState.activeVlmModelId && uiState.vlmLoading,
                progress = downloads[spec.id],
                onTap = { if (spec.id in installedModelIds) onActivateModel(spec) },
                onDownload = { onDownloadModel(spec) },
                onCancel = { onCancelDownload(spec.id) },
                onDelete = { onDeleteModel(spec) },
            )
        }

        item { SectionHeader("Speech") }
        itemsIndexed(sttModels) { index, spec ->
            ModelRow(
                index = index,
                count = sttModels.size,
                spec = spec,
                installed = spec.id in installedModelIds,
                active = spec.id == uiState.activeSttModelId && spec.id in installedModelIds,
                loading = false,
                progress = downloads[spec.id],
                onTap = { if (spec.id in installedModelIds) onActivateModel(spec) },
                onDownload = { onDownloadModel(spec) },
                onCancel = { onCancelDownload(spec.id) },
                onDelete = { onDeleteModel(spec) },
            )
        }

        if (otherModels.isNotEmpty()) {
            item { Spacer(Modifier.height(10.dp)) }
            item {
                ConnectedCardItem(
                    index = 0,
                    count = if (otherExpanded) otherModels.size + 1 else 1,
                    onClick = { otherExpanded = !otherExpanded },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Other models",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Optional alternates",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = if (otherExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            contentDescription = if (otherExpanded) "Collapse" else "Expand",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (otherExpanded) {
                itemsIndexed(otherModels) { index, spec ->
                    ModelRow(
                        index = index + 1,
                        count = otherModels.size + 1,
                        spec = spec,
                        installed = spec.id in installedModelIds,
                        active = (spec.id == uiState.activeVlmModelId || spec.id == uiState.activeSttModelId) && spec.id in installedModelIds,
                        loading = spec.id == uiState.activeVlmModelId && uiState.vlmLoading,
                        progress = downloads[spec.id],
                        onTap = { if (spec.id in installedModelIds) onActivateModel(spec) },
                        onDownload = { onDownloadModel(spec) },
                        onCancel = { onCancelDownload(spec.id) },
                        onDelete = { onDeleteModel(spec) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelRow(
    index: Int,
    count: Int,
    spec: ModelSpec,
    installed: Boolean,
    active: Boolean,
    loading: Boolean,
    progress: DownloadProgress?,
    onTap: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val container = if (active) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    ConnectedCardItem(
        index = index,
        count = count,
        containerColor = container,
        onClick = if (installed && !active) onTap else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (installed) {
                    Icon(
                        imageVector = if (active) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = spec.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${spec.subtitle} • ${formatSize(spec.sizeMb)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (progress != null && progress.error == null) {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel")
                    }
                } else if (!installed) {
                    FilledTonalButton(
                        onClick = onDownload,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Get")
                    }
                } else {
                    if (active) {
                        StatusBadge(
                            label = if (loading) "Loading…" else "Active",
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Remove",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (progress != null && progress.error == null) {
                Spacer(Modifier.height(10.dp))
                if (progress.extracting) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
                    Spacer(Modifier.height(4.dp))
                    Text("Unpacking…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    LinearProgressIndicator(
                        progress = { progress.fraction },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                    Spacer(Modifier.height(4.dp))
                    val dlMb = progress.bytesDownloaded / (1024 * 1024)
                    val totMb = (progress.totalBytes / (1024 * 1024)).coerceAtLeast(1)
                    Text(
                        "$dlMb / $totMb MB (${(progress.fraction * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (progress?.error != null) {
                Spacer(Modifier.height(6.dp))
                Text(progress.error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun SettingsTab(
    uiState: AgentUiState,
    onToggleOverlay: (Boolean) -> Unit,
    onToggleAutoSpeak: (Boolean) -> Unit,
    onChangeThemeMode: (ThemeMode) -> Unit,
    onTogglePureBlack: (Boolean) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        item { SectionHeader("Appearance") }
        item {
            ConnectedCardItem(index = 0, count = 2) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        "Theme",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(10.dp))
                    val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        modes.forEachIndexed { idx, (mode, label) ->
                            SegmentedButton(
                                selected = uiState.themeMode == mode,
                                onClick = { onChangeThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                            ) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
        item {
            SettingSwitchItem(
                index = 1,
                count = 2,
                icon = Icons.Rounded.Contrast,
                title = "Pure black",
                subtitle = "AMOLED dark background",
                checked = uiState.pureBlack,
                onCheckedChange = onTogglePureBlack,
            )
        }

        item { SectionHeader("Assistant") }
        item {
            SettingSwitchItem(
                index = 0,
                count = 2,
                icon = Icons.Rounded.Layers,
                title = "Floating pill",
                subtitle = "Status pill over any app",
                checked = uiState.overlayVisible,
                onCheckedChange = onToggleOverlay,
            )
        }
        item {
            SettingSwitchItem(
                index = 1,
                count = 2,
                icon = Icons.Rounded.RecordVoiceOver,
                title = "Speak answers",
                subtitle = "Read visual answers aloud",
                checked = uiState.autoSpeak,
                onCheckedChange = onToggleAutoSpeak,
            )
        }

        item { SectionHeader("Safety") }
        item {
            ConnectedCardItem(index = 0, count = 1) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "Payments and banking apps are always blocked. Send, post, delete, and call pause 2.5s so \"stop\" cancels first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun formatSize(mb: Int): String =
    if (mb >= 1000) String.format(Locale.US, "%.1f GB", mb / 1024f) else "$mb MB"
