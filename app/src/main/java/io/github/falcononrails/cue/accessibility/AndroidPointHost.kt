package io.github.falcononrails.cue.accessibility

import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import io.github.falcononrails.cue.core.AgentAction
import io.github.falcononrails.cue.core.PointHost
import io.github.falcononrails.cue.core.SafetyGuard
import io.github.falcononrails.cue.core.SafetyVerdict
import io.github.falcononrails.cue.core.UiNode
import io.github.falcononrails.cue.core.UiSnapshot

internal class AndroidPointHost(private val service: CueAccessibilityService) : PointHost {
    private fun systemActivity(action: String): ComponentName? {
        val flags = PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY
        val info = service.packageManager.resolveActivity(Intent(action), flags)?.activityInfo ?: return null
        if (!info.exported || info.packageName == "android") return null
        return ComponentName(info.packageName, info.name)
    }

    private val search by lazy { systemActivity(Settings.ACTION_APP_SEARCH_SETTINGS) }
    override val settingsPackage by lazy { systemActivity(Settings.ACTION_SETTINGS)?.packageName }
    override val searchPackage get() = search?.packageName
    override fun capture() = service.captureUiSnapshot()

    override fun openSettingsSearch(): Boolean {
        val component = search ?: return false
        if (service.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return false
        return runCatching {
            service.startActivity(Intent(Settings.ACTION_APP_SEARCH_SETTINGS)
                .setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    override suspend fun enterSearch(query: String, field: UiNode, screen: UiSnapshot): Boolean {
        if (screen.packageName != searchPackage || !field.editable || !field.isSearchField(false)) return false
        val action = AgentAction.TypeText(query, field.id, submit = false)
        if (SafetyGuard.evaluate(action, screen).verdict != SafetyVerdict.ALLOW) return false
        return service.executeTypeText(query, field.id, screen, submit = false)
    }

    override fun scroll(list: UiNode, screen: UiSnapshot, forward: Boolean): Boolean {
        val live = AccessibilityTreeExtractor.findMatchingLiveNode(service.rootInActiveWindow, list, screen)
            ?: return false
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return live.isScrollable && live.performAction(action)
    }
}
