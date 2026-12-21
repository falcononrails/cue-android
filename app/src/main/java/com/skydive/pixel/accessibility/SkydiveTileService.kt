package com.skydive.pixel.accessibility

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.skydive.pixel.agent.AgentOrchestrator

class SkydiveTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val orchestrator = AgentOrchestrator.getInstance(applicationContext)
        val service = SkydiveAccessibilityService.getInstance()
        if (service == null) {
            qsTile?.state = Tile.STATE_INACTIVE
            qsTile?.subtitle = "Enable Accessibility"
            qsTile?.updateTile()
            return
        }
        orchestrator.setOverlayVisible(true)
        orchestrator.toggleVoiceCapture()
        refreshTile()
    }

    private fun refreshTile() {
        val connected = SkydiveAccessibilityService.isConnected.value
        qsTile?.apply {
            state = if (connected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = if (connected) "Ready" else "Setup needed"
            updateTile()
        }
    }
}
