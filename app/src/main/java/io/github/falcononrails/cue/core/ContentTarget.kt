package io.github.falcononrails.cue.core

/** Evidence for opening content has to come from the UI, not just a word in a label. */
internal object ContentTarget {
    private val media = Regex("""\b(?:photo|image|picture|thumbnail|preview)s?\b""")
    private val numbered = Regex("""(?: (?:number |no )?\d+(?: of \d+)?)?$""")
    private val tab = Regex("""(?:^| )(?:tab|onglet)(?: \d+(?: of \d+)?)?$""")
    private val reveal = Regex("""^(?:view|show|see|expand)(?: all)? (?:the )?""")
    private val unsafe = Regex("""^(?:add|edit|create|cancel|stop|close|remove|delete|send|share|save|confirm|accept|allow|enable|disable|install|ajouter|annuler|fermer)(?: |$)""")

    fun mediaKey(label: String): String =
        media.replace(FastPathRouter.normalize(label), "photo").replace(numbered, "")

    private fun isPreview(label: String): Boolean {
        val key = mediaKey(label)
        return "photo" in key.split(' ') && !unsafe.containsMatchIn(key)
    }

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

    private fun candidates(subject: String, screen: UiSnapshot): List<UiNode> {
        val key = FastPathRouter.normalize(subject)
        if (key.isEmpty() || unsafe.containsMatchIn(key) || screen.packageName.isBlank() ||
            screen.packageName.contains("launcher", true) || screen.packageName.endsWith(".settings")
        ) return emptyList()
        return screen.nodes.filter { node ->
            node.clickable && node.enabled && !node.selected && !node.editable && !node.checkable && !node.checked &&
                !node.scrollable && (node.packageName.isEmpty() || node.packageName == screen.packageName) &&
                !unsafe.containsMatchIn(FastPathRouter.normalize(node.displayLabel()))
        }
    }

    private fun UiNode.isPhoto() = className.endsWith("ImageView") && isPreview(displayLabel())

    /** Only numbered, read-only destinations can be chosen by the model for a content request. */
    fun choices(subject: String, screen: UiSnapshot): Set<Int> =
        candidates(subject, screen).filter { node ->
            val label = FastPathRouter.normalize(node.displayLabel())
            label.isNotEmpty() && (node.isPhoto() || node.isTab(screen) || node.expandable || reveal.containsMatchIn(label)) &&
                SafetyGuard.evaluate(AgentAction.TapNode(node.id), screen, subject).verdict == SafetyVerdict.ALLOW
        }.mapTo(linkedSetOf()) { it.id }

    fun preview(subject: String, screen: UiSnapshot): AgentAction.TapNode? {
        val key = FastPathRouter.normalize(subject)
        val requested = mediaKey(key)
        val photos = candidates(subject, screen).filter { it.isPhoto() }
        val words = requested.split(' ')
        if ("photo" in words && words.any { it in FastPathRouter.ordinalMap }) {
            return FastPathRouter.matchOrdinalNode(subject, screen.copy(nodes = photos))
        }
        val node = photos.filter {
            val label = mediaKey(it.displayLabel())
            label == "$key photo" || label == "photo of $key" || label == requested
        }.minWithOrNull(compareBy({ it.boundsTop }, { it.boundsLeft })) ?: return null
        return AgentAction.TapNode(node.id, node.displayLabel())
    }

    fun resolve(subject: String, screen: UiSnapshot): AgentAction.TapNode? {
        val key = FastPathRouter.normalize(subject)
        val matches = candidates(subject, screen).filter { node ->
            val label = FastPathRouter.normalize(node.displayLabel())
            (node.isTab(screen) && (label == key || label.replace(tab, "").trim() == key)) ||
                (node.expandable && label == key) ||
                (reveal.containsMatchIn(label) && label.replace(reveal, "") == key)
        }.distinctBy { it.actionKey() }
        if (matches.size > 1) return null
        val action = matches.singleOrNull()?.let { AgentAction.TapNode(it.id, it.displayLabel()) }
            ?: preview(subject, screen) ?: return null
        return action.takeIf { SafetyGuard.evaluate(it, screen, subject).verdict == SafetyVerdict.ALLOW }
    }
}
