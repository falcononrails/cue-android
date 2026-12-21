package com.skydive.pixel.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.skydive.pixel.core.AppEntry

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

    fun launch(packageName: String): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun findBestPackageByName(name: String): String? {
        val target = name.lowercase().trim()
        val apps = getApps()
        return apps.firstOrNull { it.label.equals(target, ignoreCase = true) }?.packageName
            ?: apps.firstOrNull { it.label.lowercase().contains(target) }?.packageName
            ?: apps.firstOrNull { it.aliases.any { a -> a.equals(target, ignoreCase = true) } }?.packageName
    }

    private fun buildAliases(label: String, pkg: String): List<String> = buildList {
        val lower = label.lowercase()
        if (lower.startsWith("google ")) {
            add(lower.removePrefix("google ").trim())
        }
        when {
            pkg.contains("maps") -> { add("maps"); add("google maps"); add("navigation") }
            pkg.contains("youtube") && !pkg.contains("music") -> { add("youtube"); add("yt") }
            pkg.contains("chrome") -> { add("chrome"); add("browser") }
            pkg.contains("camera") -> { add("camera"); add("cam") }
            pkg.contains("photos") -> { add("photos"); add("gallery") }
            pkg.contains("settings") -> { add("settings"); add("parametres") }
            pkg.contains("whatsapp") -> add("whatsapp")
            pkg.contains("telegram") -> add("telegram")
            pkg.contains("gmail") -> { add("gmail"); add("mail"); add("email") }
            pkg.contains("spotify") -> add("spotify")
            pkg.contains("clock") || pkg.contains("deskclock") -> { add("clock"); add("alarm"); add("timer") }
            pkg.contains("calculator") -> { add("calculator"); add("calc") }
            pkg.contains("calendar") -> add("calendar")
        }
    }.distinct()
}
