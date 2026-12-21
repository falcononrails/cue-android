package com.skydive.pixel.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.skydive.pixel.accessibility.SkydiveAccessibilityService
import com.skydive.pixel.core.AppEntry
import com.skydive.pixel.core.FastPathRouter

class AppLauncherIndex(private val context: Context) {

    @Volatile
    private var cachedApps: List<AppEntry> = emptyList()

    fun getApps(forceRefresh: Boolean = false): List<AppEntry> {
        if (!forceRefresh && cachedApps.isNotEmpty()) return cachedApps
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
            )
        }.distinctBy { it.packageName }
        cachedApps = entries
        return entries
    }

    fun launch(packageName: String, launcherContext: Context = context): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: run {
            Log.w("SkydivePixel", "LaunchApp no launch intent for $packageName")
            return false
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Prefer launching from AccessibilityService so Android 14-17 grants BAL exemption.
        val host = SkydiveAccessibilityService.getInstance() ?: launcherContext
        return try {
            host.startActivity(launchIntent)
            Log.i("SkydivePixel", "LaunchApp $packageName ok=true via=${host.javaClass.simpleName}")
            true
        } catch (t: Throwable) {
            Log.w("SkydivePixel", "LaunchApp $packageName failed: ${t.message}")
            false
        }
    }

    fun findBestPackageByName(name: String): String? {
        val qNorm = FastPathRouter.normalize(name)
        if (qNorm.isBlank()) return null
        val qStripped = qNorm.removePrefix("google ").trim()
        val queries = if (qStripped != qNorm && qStripped.isNotBlank()) listOf(qNorm, qStripped) else listOf(qNorm)

        var bestPkg: String? = null
        var bestScore = 0.0
        for (app in getApps()) {
            val candidates = (listOf(app.label) + app.aliases).map { FastPathRouter.normalize(it) }
            val score = queries.maxOf { q ->
                candidates.maxOfOrNull { c -> FastPathRouter.similarity(q, c) } ?: 0.0
            }
            if (score > bestScore) {
                bestScore = score
                bestPkg = app.packageName
            }
        }
        return if (bestScore >= 0.70) bestPkg else null
    }

    private fun buildAliases(label: String, pkg: String): List<String> = buildList {
        val lower = label.lowercase()
        if (lower.startsWith("google ")) {
            add(lower.removePrefix("google ").trim())
        } else if (pkg.startsWith("com.google.android.") && lower.isNotBlank()) {
            add("google $lower")
        }
        when {
            pkg.contains("maps") -> { add("maps"); add("google maps"); add("navigation") }
            pkg.contains("youtube") && !pkg.contains("music") -> { add("youtube"); add("yt") }
            pkg.contains("chrome") -> { add("chrome"); add("google chrome"); add("browser") }
            pkg.contains("camera") -> { add("camera"); add("cam") }
            pkg.contains("photos") -> { add("photos"); add("google photos"); add("gallery") }
            pkg.contains("settings") -> { add("settings"); add("parametres") }
            pkg.contains("whatsapp") -> add("whatsapp")
            pkg.contains("telegram") -> add("telegram")
            pkg.contains("gmail") -> { add("gmail"); add("mail"); add("email") }
            pkg.contains("spotify") -> add("spotify")
            pkg.contains("clock") || pkg.contains("deskclock") -> { add("clock"); add("google clock"); add("alarm"); add("timer") }
            pkg.contains("calculator") -> { add("calculator"); add("calc") }
            pkg.contains("calendar") -> { add("calendar"); add("google calendar") }
            pkg.contains("apps.weather") -> { add("weather"); add("pixel weather"); add("google weather") }
        }
    }.distinct()
}
