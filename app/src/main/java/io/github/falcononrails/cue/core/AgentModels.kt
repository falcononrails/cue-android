package io.github.falcononrails.cue.core

data class UiNode(
    val id: Int,
    val text: String = "",
    val contentDescription: String = "",
    val hintText: String = "",
    val className: String = "",
    val packageName: String = "",
    val viewId: String = "",
    val boundsLeft: Int = 0,
    val boundsTop: Int = 0,
    val boundsRight: Int = 0,
    val boundsBottom: Int = 0,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val horizontalScroll: Boolean = false,
    val checked: Boolean = false,
    val enabled: Boolean = true,
    val path: List<Int> = emptyList(),
    val selected: Boolean = false,
    val checkable: Boolean = false,
    // Multiple text nodes in a card can share the same clickable ancestor.
    val clickDepth: Int? = null,
    val searchPlaceholder: Boolean = false,
    val expandable: Boolean = false,
) {
    internal fun actionKey(): List<Int> = clickDepth?.let { path.take(it) } ?: listOf(-1, id)

    fun displayLabel(): String {
        val primary = text.trim()
        if (primary.isNotEmpty()) return primary
        val desc = contentDescription.trim()
        if (desc.isNotEmpty()) return desc
        val hint = hintText.trim()
        if (hint.isNotEmpty()) return hint
        return viewId.substringAfterLast('/').replace('_', ' ').trim()
    }

    fun searchableText(): String =
        listOf(text, contentDescription, hintText)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()

    fun isSearchField(allowTypedText: Boolean = true): Boolean {
        // Avoid matching the package prefix in a view ID, or buttons like "Clear search".
        fun startsWithSearch(label: String) = FastPathRouter.normalize(label).substringBefore(' ') in searchLabels
        if (searchPlaceholder && editable) return true
        if (startsWithSearch(hintText) || startsWithSearch(contentDescription)) return true
        val visible = FastPathRouter.normalize(text)
        if (!editable) {
            val role = FastPathRouter.normalize(viewId.substringAfterLast('/'))
            return startsWithSearch(visible) || role.startsWith("navigation search") ||
                role in setOf("search button", "search omnibox text box", "search bar", "search query")
        }
        if (allowTypedText && (visible in searchLabels || visible == "search here")) return true
        return FastPathRouter.normalize(viewId.substringAfterLast('/'))
            .split(' ').any { it in searchLabels }
    }

    private companion object {
        val searchLabels = setOf("search", "rechercher", "recherche")
    }

    fun centerX(): Float = (boundsLeft + boundsRight) / 2f
    fun centerY(): Float = (boundsTop + boundsBottom) / 2f
    fun width(): Int = (boundsRight - boundsLeft).coerceAtLeast(0)
    fun height(): Int = (boundsBottom - boundsTop).coerceAtLeast(0)
}

data class UiSnapshot(
    val packageName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val nodes: List<UiNode>,
    val timestampMs: Long = System.currentTimeMillis(),
    val windowId: Int = -1,
) {
    fun findNodeById(id: Int): UiNode? = nodes.firstOrNull { it.id == id }

    /** Prefer a row of cards over the page around it. Skip narrow toolbars and small chip strips. */
    fun moreResultsTarget(): UiNode? {
        val lists = nodes.filter {
            it.enabled && it.scrollable && it.packageName == packageName &&
                it.width() >= screenWidth / 3 && it.height() >= screenHeight / 6
        }
        return lists.maxWithOrNull(compareBy<UiNode> { it.horizontalScroll }.thenBy { it.width() * it.height() })
    }

    fun toCompactPromptString(maxNodes: Int = 35): String {
        if (nodes.isEmpty()) return "(empty)"
        val prioritized = nodes
            .sortedByDescending { node ->
                when {
                    node.editable -> 3
                    node.clickable && node.displayLabel().isNotBlank() -> 2
                    node.displayLabel().isNotBlank() -> 1
                    else -> 0
                }
            }
            .take(maxNodes)
            .sortedBy { it.id }
        return prioritized.joinToString("\n") { node ->
            val label = node.displayLabel().replace("\n", " ").take(48)
            val tag = when {
                node.editable -> "E"
                node.clickable -> "C"
                node.scrollable -> "S"
                else -> "T"
            }
            if (label.isNotEmpty()) "[${node.id}:$tag] $label" else "[${node.id}:$tag]"
        }
    }
}

data class AppEntry(
    val label: String,
    val packageName: String,
    val aliases: List<String> = emptyList(),
    val preinstalled: Boolean = false,
) {
    internal val normalizedNames = (listOf(label) + aliases).map(FastPathRouter::normalize).distinct()
}

enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

enum class NavigateTarget { HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }

enum class SystemQueryKind { ANDROID_VERSION, BATTERY, TIME, DATE }

sealed class AgentAction {
    data class TapNode(val nodeId: Int, val label: String = "") : AgentAction()
    data class TapCoordinate(val normX: Int, val normY: Int, val reason: String = "") : AgentAction()
    data class TypeText(val text: String, val nodeId: Int? = null, val submit: Boolean = false) : AgentAction()
    data class Scroll(val direction: ScrollDirection, val advanceList: Boolean = false) : AgentAction()
    data class Navigate(val target: NavigateTarget) : AgentAction()
    data class LaunchApp(val appName: String, val packageName: String = "") : AgentAction()
    data class HighlightNode(val nodeId: Int, val label: String = "") : AgentAction()
    data class HighlightCoordinate(val normX: Int, val normY: Int, val reason: String = "") : AgentAction()
    data class SetAlarm(val hour: Int? = null, val minute: Int? = null, val label: String = "") : AgentAction()
    data class SetTimer(val seconds: Int? = null, val label: String = "") : AgentAction()
    data class SystemQuery(val kind: SystemQueryKind) : AgentAction()
    data class Answer(val text: String) : AgentAction()
    data class Wait(val ms: Long = 500L) : AgentAction()
    data class Done(val summary: String) : AgentAction()
    data class Blocked(val reason: String) : AgentAction()
    data class EscalateToVision(val reason: String) : AgentAction()
    data object Stop : AgentAction()
}

enum class ExecutionRoute {
    FAST_PATH,
    VISION,
    SAFETY,
    SYSTEM,
}

data class ExecutionStep(
    val timestampMs: Long = System.currentTimeMillis(),
    val transcript: String,
    val route: ExecutionRoute,
    val actionSummary: String,
    val latencyMs: Long,
    val sttLatencyMs: Long? = null,
    val detail: String = "",
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class AgentStatus {
    IDLE,
    LISTENING,
    TRANSCRIBING,
    FAST_PATH,
    THINKING,
    COUNTDOWN,
    BLOCKED,
    ERROR,
}

data class AgentUiState(
    val status: AgentStatus = AgentStatus.IDLE,
    val transcript: String = "",
    val activeAnswer: String = "",
    val statusMessage: String = "Ready",
    val lastActionTitle: String = "",
    val lastActionMeta: String = "",
    val countdownRemainingMs: Long = 0L,
    val countdownTotalMs: Long = 2500L,
    val pendingSendLabel: String = "",
    val activeBackendLabel: String = "Not loaded",
    val sttBackendLabel: String = "Android Offline STT",
    val activeVlmModelId: String = "",
    val activeSttModelId: String = "parakeet-tdt-v3-int8",
    val vlmLoading: Boolean = false,
    val history: List<ExecutionStep> = emptyList(),
    val overlayVisible: Boolean = true,
    val listeningSessionActive: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pureBlack: Boolean = false,
    val lastError: String = "",
)
