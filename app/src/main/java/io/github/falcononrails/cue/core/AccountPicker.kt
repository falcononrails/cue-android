package io.github.falcononrails.cue.core

/** Identify accounts by their roles, never by scanning arbitrary email addresses in an inbox. */
internal object AccountPicker {
    private val address = Regex("""[\p{L}\d._%+'-]+@[\p{L}\d.-]+\.[\p{L}]{2,}""")
    private val accountId = Regex("""\b(account|accounts|profile|profiles)\b""")
    private val actions = Regex("""\b(add|remove|delete|create|manage|edit|sign out|log out|settings|photo|picture)\b""")
    private val opener = Regex("""^(?:google |your |my )?(?:switch accounts?|accounts?|account switcher|profile|profile menu|profile switcher|signed in)\b""")
    private fun UiNode.role() = FastPathRouter.normalize(viewId.substringAfterLast('/'))
    private fun UiNode.label() = FastPathRouter.normalize(contentDescription.ifBlank { text })
    private fun UiSnapshot.controls() = nodes.filter {
        it.packageName == packageName && it.enabled && it.clickable && !it.editable && !it.checkable
    }

    fun identity(node: UiNode): String? = address.find(node.searchableText())?.value?.lowercase()

    fun opener(screen: UiSnapshot): UiNode? {
        val buttons = screen.controls().filter {
            val label = it.label()
            val role = it.role()
            !actions.containsMatchIn(label.substringBefore("account and settings")) && !actions.containsMatchIn(role) &&
                (role.contains("selected account") || role.contains("account switcher") ||
                    opener.containsMatchIn(label) && (identity(it) != null || label.split(' ').size <= 4))
        }
        return buttons.singleOrNull { identity(it) != null } ?: buttons.singleOrNull()
    }

    fun expand(screen: UiSnapshot) = screen.controls().singleOrNull {
        val label = it.label()
        (label.contains("expand account") || label.contains("show all accounts") ||
            label == "more accounts") && !actions.containsMatchIn(label)
    }

    fun choices(screen: UiSnapshot): List<UiNode> {
        val picker = screen.nodes.any { node ->
            node.packageName == screen.packageName &&
                (node.role() in setOf("accounts", "account list", "profiles") ||
                    node.label().let { it.contains("collapse account") || it == "switch account" ||
                        it == "choose an account" || it == "add another account" })
        }
        if (!picker) return emptyList()
        val current = screen.nodes.firstNotNullOfOrNull {
            if (it.selected || it.checked || it.label().contains("signed in") || it.role().contains("header")) identity(it) else null
        }
        return screen.controls().filter {
            val role = it.role()
            val id = identity(it)
            !it.selected && !it.checked && id != null && id != current &&
                !actions.containsMatchIn(role) && !role.contains("header") && !role.contains("selected") &&
                !it.label().contains("signed in") &&
                (accountId.containsMatchIn(role) || it.text.equals(id, true))
        }.sortedWith(compareBy({ it.boundsTop }, { it.boundsLeft }))
            .distinctBy { it.actionKey() }.distinctBy { identity(it) }
    }

    fun visible(screen: UiSnapshot) = expand(screen) != null || choices(screen).isNotEmpty()
}

internal object TravelField {
    private val destination = setOf(
        "where to", "where are you going", "destination", "enter destination",
        "choose destination", "add destination", "search destination", "set destination",
        "ou allez vous", "ou va t on", "saisir la destination",
    )

    fun find(screen: UiSnapshot): UiNode? {
        val fields = screen.nodes.filter { node ->
            node.enabled && node.packageName == screen.packageName && (node.editable || node.clickable) &&
                listOf(node.hintText, node.contentDescription, node.text).any {
                    FastPathRouter.normalize(it) in destination
                }
        }
        return fields.singleOrNull { it.editable } ?: fields.distinctBy { it.actionKey() }.singleOrNull()
    }
}
