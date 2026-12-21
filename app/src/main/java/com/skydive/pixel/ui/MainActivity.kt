package com.skydive.pixel.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.skydive.pixel.accessibility.SkydiveAccessibilityService
import com.skydive.pixel.agent.AgentOrchestrator

class MainActivity : ComponentActivity() {

    private lateinit var orchestrator: AgentOrchestrator
    private val micGrantedState = mutableStateOf(false)
    private val notifGrantedState = mutableStateOf(true)

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGrantedState.value = granted
    }

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifGrantedState.value = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        orchestrator = AgentOrchestrator.getInstance(applicationContext)
        refreshPermissions()

        setContent {
            val uiState by orchestrator.uiState.collectAsState()
            val installed by orchestrator.installedModelIds.collectAsState()
            val downloads by orchestrator.downloadManager.activeDownloads.collectAsState()
            val a11yConnected by SkydiveAccessibilityService.isConnected.collectAsState()

            SkydivePixelTheme {
                MainScreen(
                    uiState = uiState,
                    installedModelIds = installed,
                    downloads = downloads,
                    accessibilityEnabled = a11yConnected,
                    micGranted = micGrantedState.value,
                    notificationsGranted = notifGrantedState.value,
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    onRequestNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onToggleOverlay = { orchestrator.setOverlayVisible(it) },
                    onMicClick = {
                        if (!micGrantedState.value) {
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            orchestrator.toggleVoiceCapture()
                        }
                    },
                    onStopClick = { orchestrator.stopNow("STOP button pressed") },
                    onSubmitCommand = { orchestrator.submitTextCommand(it) },
                    onDownloadModel = { orchestrator.downloadModel(it) },
                    onCancelDownload = { orchestrator.cancelDownload(it) },
                    onDeleteModel = { orchestrator.deleteModel(it) },
                    onPreloadVlm = { orchestrator.preloadVlm(it) },
                    onUnloadVlm = { orchestrator.unloadVlm() },
                    onSelectVlm = { orchestrator.selectVlmModel(it) },
                    onSelectStt = { orchestrator.selectSttModel(it) },
                    onToggleAutoSpeak = { orchestrator.setAutoSpeak(it) },
                    onToggleBackgroundService = { orchestrator.setBackgroundServiceEnabled(it) },
                    onToggleThinking = { orchestrator.setThinkingEnabled(it) },
                    onChangeCountdownMs = { orchestrator.setSendCountdownMs(it) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        orchestrator.refreshInstalledModels()
    }

    private fun refreshPermissions() {
        micGrantedState.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        notifGrantedState.value = if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
