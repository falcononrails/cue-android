package io.github.falcononrails.cue.core

/** Evidence for opening content has to come from the UI, not just a word in a label. */
internal object ContentTarget {
    private val media = Regex("""\b(?:photo|image|picture|thumbnail|preview)s?\b""")
    private val numbered = Regex("""(?: (?:number |no )?\d+(?: of \d+)?)?$""")
    private val tab = Regex("""(?:^| )(?:tab|onglet)(?: \d+(?: of \d+)?)?$""")
    private val unsafe = Regex("""^(?:add|edit|create|cancel|stop|close|remove|delete|send|share|save|confirm|accept|allow|enable|disable|install|ajouter|annuler|fermer)(?: |$)""")

    fun mediaKey(label: String): String =
        media.replace(FastPathRouter.normalize(label), "photo").replace(numbered, "")

    // Sharing a noun with an action is not permission to perform that action.
    fun unrelatedAction(query: String, label: String): Boolean {
        val verb = unsafe.find(label)?.value?.trim() ?: return false
        return query.substringBefore(' ') != verb && " $label ".contains(" $query ")
    }

    private fun UiNode.isTab(screen: UiSnapshot): Boolean {
        if (className.endsWith("Tab") || tab.containsMatchIn(FastPathRouter.normalize(contentDescription))) return true
        // Some tab strips expose only TextViews. Look for an active sibling in the same row.
        if (height() == 0 || width() > screen.screenWidth / 2 || className.endsWith("Button")) return false
        return screen.nodes.any { peer ->
            peer.selected && peer.packageName == packageName &&
                (peer.boundsRight <= boundsLeft || peer.boundsLeft >= boundsRight) &&
                peer.height() > 0 && kotlin.math.abs(peer.centerY() - centerY()) < minOf(height(), peer.height()) / 2
        }
    }

    fun resolve(subject: String, screen: UiSnapshot): AgentAction.TapNode? {
        val key = FastPathRouter.normalize(subject)
        if (key.isEmpty() || unsafe.containsMatchIn(key) || screen.packageName.isBlank() ||
            screen.packageName.contains("launcher", true) || screen.packageName.endsWith(".settings")
        ) return null
        val candidates = screen.nodes.filter {
            it.clickable && it.enabled && !it.selected && !it.editable && !it.checkable && !it.checked &&
                !it.scrollable && (it.packageName.isEmpty() || it.packageName == screen.packageName)
        }
        val destination = candidates.singleOrNull { node ->
            val label = FastPathRouter.normalize(node.displayLabel())
            (label == key || label.replace(tab, "").trim() == key) && node.isTab(screen)
        }
        // Already on the requested page? Prefer its named previews to a heading or "Add …".
        val requestedMedia = mediaKey(key)
        val node = destination ?: candidates.filter { node ->
            if (!node.className.endsWith("ImageView")) return@filter false
            val label = mediaKey(node.displayLabel())
            label == "$key photo" || label == "photo of $key" || (label == requestedMedia && "photo" in label)
        }.minWithOrNull(compareBy({ it.boundsTop }, { it.boundsLeft })) ?: return null
        val action = AgentAction.TapNode(node.id, node.displayLabel())
        return action.takeIf { SafetyGuard.evaluate(it, screen, subject).verdict == SafetyVerdict.ALLOW }
    }
}
