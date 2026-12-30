package io.github.falcononrails.cue.accessibility

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import io.github.falcononrails.cue.core.UiNode
import io.github.falcononrails.cue.core.UiSnapshot

object AccessibilityTreeExtractor {

    private const val MAX_NODES = 120
    private const val MIN_SIZE_PX = 16

    fun extract(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        ignoredPackage: String,
    ): UiSnapshot {
        if (root == null) {
            return UiSnapshot(
                packageName = "",
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                nodes = emptyList(),
            )
        }

        val activePkg = root.packageName?.toString().orEmpty()
        val collected = mutableListOf<UiNode>()
        val seenKeys = mutableSetOf<String>()
        var nextId = 1
        val path = mutableListOf<Int>()
        var remaining = 1_000

        fun walk(node: AccessibilityNodeInfo?, ancestorClickDepth: Int?, selected: Boolean, checkable: Boolean, parentExpands: Boolean) {
            if (node == null || collected.size >= MAX_NODES || path.size > 64 || --remaining < 0) return
            val pkg = node.packageName?.toString().orEmpty()
            if (pkg == ignoredPackage || node.isPassword) return

            val clickDepth = if (node.isClickable) path.size else ancestorClickDepth
            val isSelected = node.isSelected || (selected && !node.isClickable)
            val isCheckable = node.isCheckable || (checkable && !node.isClickable)
            val expands = if (!node.isClickable) parentExpands else node.actionList.any {
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND.id
            }

            if (node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val inScreen = rect.right > 0 && rect.bottom > 0 &&
                    rect.left < screenWidth && rect.top < screenHeight &&
                    rect.width() >= MIN_SIZE_PX && rect.height() >= MIN_SIZE_PX

                if (inScreen) {
                    val text = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val hint = node.hintText?.toString()?.trim().orEmpty()
                    val isEditable = node.isEditable
                    val isClickable = clickDepth != null
                    val isScrollable = node.isScrollable

                    val hasMeaning = text.isNotEmpty() || desc.isNotEmpty() || hint.isNotEmpty() || isEditable
                    val useful = hasMeaning || node.isClickable || isScrollable

                    if (useful) {
                        val effectiveLabel = text.ifEmpty { desc }.ifEmpty { hint }
                        // Deduplicate identical label at nearly identical bounds (common in Compose wrappers)
                        val dedupKey = "${effectiveLabel.lowercase()}|${rect.left / 12}|${rect.top / 12}|${rect.right / 12}|${rect.bottom / 12}|$isClickable|$isEditable"
                        val role = node.viewIdResourceName.orEmpty().substringAfterLast('/')
                        if (effectiveLabel.isEmpty() && !isEditable && !isScrollable &&
                            !role.startsWith("navigation_search") && role != "search_button") {
                            // Skip empty unlabeled clickable containers unless they have no labeled child
                        } else if (seenKeys.add(dedupKey)) {
                            collected.add(
                                UiNode(
                                    id = nextId++,
                                    text = text,
                                    contentDescription = desc,
                                    hintText = hint,
                                    className = node.className?.toString().orEmpty(),
                                    packageName = pkg,
                                    viewId = node.viewIdResourceName.orEmpty(),
                                    boundsLeft = rect.left.coerceAtLeast(0),
                                    boundsTop = rect.top.coerceAtLeast(0),
                                    boundsRight = rect.right.coerceAtMost(screenWidth),
                                    boundsBottom = rect.bottom.coerceAtMost(screenHeight),
                                    clickable = isClickable,
                                    editable = isEditable,
                                    scrollable = isScrollable,
                                    horizontalScroll = isScrollable && scrollsHorizontally(node),
                                    checked = if (Build.VERSION.SDK_INT >= 36) {
                                        node.checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE
                                    } else {
                                        @Suppress("DEPRECATION")
                                        node.isChecked
                                    },
                                    enabled = node.isEnabled,
                                    path = path.toList(),
                                    selected = isSelected,
                                    checkable = isCheckable,
                                    clickDepth = clickDepth,
                                    expandable = expands,
                                ),
                            )
                        }
                    }
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (collected.size >= MAX_NODES || remaining <= 0) break
                val child = try {
                    node.getChild(i)
                } catch (_: Exception) {
                    null
                }
                if (child != null) {
                    path.add(i)
                    walk(child, clickDepth, isSelected, isCheckable, expands)
                    path.removeAt(path.lastIndex)
                }
            }
        }

        walk(root, null, false, false, false)

        return UiSnapshot(
            packageName = activePkg,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            nodes = collected.map { node ->
                // Compose often places the search hint in a separate text node
                // inside an otherwise unlabeled editor.
                if (node.editable && node.searchableText().isBlank() && collected.any { hint ->
                        !hint.editable && hint.packageName == node.packageName && hint.isSearchField(false) &&
                            hint.text.isNotBlank() && hint.boundsLeft >= node.boundsLeft &&
                            hint.boundsRight <= node.boundsRight && hint.boundsTop >= node.boundsTop &&
                            hint.boundsBottom <= node.boundsBottom
                    }) node.copy(searchPlaceholder = true) else node
            },
            windowId = root.windowId,
        )
    }

    private fun scrollsHorizontally(node: AccessibilityNodeInfo): Boolean {
        val name = node.className?.toString()
        if (name == "android.widget.HorizontalScrollView" || name?.endsWith(".ViewPager") == true) return true
        val collection = node.collectionInfo
        if (collection != null && collection.rowCount == 1 && collection.columnCount > 1) return true
        return node.actionList.any {
            it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id ||
                it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
        }
    }

    /** Follow the captured child indices, then verify the live control before touching it. */
    fun findMatchingLiveNode(
        root: AccessibilityNodeInfo?,
        target: UiNode,
        snapshot: UiSnapshot,
    ): AccessibilityNodeInfo? {
        var node = root ?: return null
        if (!target.enabled || node.windowId != snapshot.windowId ||
            node.packageName?.toString() != snapshot.packageName
        ) return null
        for (index in target.path) {
            if (index >= node.childCount) return null
            node = node.getChild(index) ?: return null
        }
        if (!node.refresh() || !node.isEnabled || !node.isVisibleToUser || node.isPassword ||
            node.packageName?.toString().orEmpty() != target.packageName ||
            node.viewIdResourceName.orEmpty() != target.viewId ||
            node.isEditable != target.editable ||
            node.text?.toString()?.trim().orEmpty() != target.text ||
            node.contentDescription?.toString()?.trim().orEmpty() != target.contentDescription ||
            node.hintText?.toString()?.trim().orEmpty() != target.hintText
        ) return null

        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.intersect(0, 0, snapshot.screenWidth, snapshot.screenHeight)) return null
        return node.takeIf {
            kotlin.math.abs(rect.left - target.boundsLeft) <= 8 &&
                kotlin.math.abs(rect.top - target.boundsTop) <= 8 &&
                kotlin.math.abs(rect.right - target.boundsRight) <= 8 &&
                kotlin.math.abs(rect.bottom - target.boundsBottom) <= 8
        }
    }
}
