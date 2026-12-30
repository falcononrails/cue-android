package io.github.falcononrails.cue.agent

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import io.github.falcononrails.cue.accessibility.CueAccessibilityService
import io.github.falcononrails.cue.core.AppEntry
import io.github.falcononrails.cue.core.FastPathRouter

class AppLauncherIndex(private val context: Context) {

    private var cachedApps: List<AppEntry> = emptyList()
    private var nextRefreshMs = 0L

    @Synchronized
    fun getApps(): List<AppEntry> {
        if (SystemClock.elapsedRealtime() < nextRefreshMs) return cachedApps
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val entries = resolved.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = info.loadLabel(pm).toString().trim()
            if (label.isEmpty()) return@mapNotNull null
            AppEntry(
                label = label,
                packageName = pkg,
                aliases = buildAliases(label, pkg),
                preinstalled = info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            )
        }.distinctBy { it.packageName }
        cachedApps = entries
        nextRefreshMs = SystemClock.elapsedRealtime() + 60_000L
        return entries
    }

    fun launch(packageName: String, launcherContext: Context = context): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Prefer launching from AccessibilityService so Android 14-17 grants BAL exemption.
        val host = CueAccessibilityService.getInstance() ?: launcherContext
        return try {
            host.startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun findBestPackageByName(name: String): String? =
        FastPathRouter.resolveApp(name, getApps())?.packageName

    private fun buildAliases(label: String, pkg: String): List<String> = buildList {
        val lower = label.lowercase()
        if (lower.startsWith("google ")) {
            add(lower.removePrefix("google ").trim())
        } else if (pkg.startsWith("com.google.android.") && lower.isNotBlank()) {
            add("google $lower")
        }
        when {
            pkg.endsWith(".maps") -> { add("maps"); add("google maps"); add("navigation") }
            pkg.contains("youtube.music") -> { add("youtube music"); add("yt music"); add("you tube music") }
            pkg.contains("youtube") && !pkg.contains("music") -> { add("youtube"); add("yt") }
            pkg.contains("chrome") -> { add("chrome"); add("google chrome"); add("browser") }
            pkg.contains("camera") -> { add("camera"); add("cam") }
            pkg.contains("photos") -> { add("photos"); add("google photos"); add("gallery") }
            pkg.contains("settings") -> { add("settings"); add("parametres") }
            pkg.contains("whatsapp") -> add("whatsapp")
            pkg.contains("telegram") -> add("telegram")
            lower == "gmail" || pkg.contains("gmail") -> { add("gmail"); add("mail"); add("email") }
            pkg.contains("spotify") -> add("spotify")
            pkg.contains("clock") || pkg.contains("deskclock") -> { add("clock"); add("google clock"); add("alarm"); add("timer") }
            pkg.contains("calculator") -> { add("calculator"); add("calc") }
            pkg.contains("calendar") -> { add("calendar"); add("google calendar") }
            pkg.contains("apps.weather") -> { add("weather"); add("pixel weather"); add("google weather") }
        }
    }.distinct()
}
