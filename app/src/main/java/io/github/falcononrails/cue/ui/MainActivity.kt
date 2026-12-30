package io.github.falcononrails.cue.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import io.github.falcononrails.cue.accessibility.CueAccessibilityService
import io.github.falcononrails.cue.agent.AgentOrchestrator

class MainActivity : ComponentActivity() {

    private lateinit var orchestrator: AgentOrchestrator
    private val micGrantedState = mutableStateOf(false)

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        micGrantedState.value = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        orchestrator = AgentOrchestrator.getInstance(applicationContext)
        refreshPermissions()

        setContent {
            val uiState by orchestrator.uiState.collectAsStateWithLifecycle()
            val installed by orchestrator.installedModelIds.collectAsStateWithLifecycle()
            val downloads by orchestrator.downloadManager.activeDownloads.collectAsStateWithLifecycle()
            val a11yConnected by CueAccessibilityService.isConnected.collectAsStateWithLifecycle()

            CueTheme(
                themeMode = uiState.themeMode,
                pureBlack = uiState.pureBlack,
            ) {
                MainScreen(
                    uiState = uiState,
                    installedModelIds = installed,
                    downloads = downloads,
                    accessibilityEnabled = a11yConnected,
                    micGranted = micGrantedState.value,
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    onToggleOverlay = { orchestrator.setOverlayVisible(it) },
                    onMicClick = {
                        if (!micGrantedState.value) {
                            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            orchestrator.toggleVoiceCapture()
                        }
                    },
                    onStopClick = { orchestrator.stopNow("Stopped") },
                    onDownloadModel = { orchestrator.downloadModel(it) },
                    onCancelDownload = { orchestrator.cancelDownload(it) },
                    onDeleteModel = { orchestrator.deleteModel(it) },
                    onActivateModel = { orchestrator.activateModel(it) },
                    onChangeThemeMode = { orchestrator.setThemeMode(it) },
                    onTogglePureBlack = { orchestrator.setPureBlack(it) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        orchestrator.refreshModelsAsync()
    }

    private fun refreshPermissions() {
        micGrantedState.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }
}
