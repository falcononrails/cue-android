package io.github.falcononrails.cue.core

import java.text.Normalizer
import java.util.Locale

enum class SafetyVerdict {
    ALLOW,
    BLOCK_PAYMENT,
    CONFIRM_BEFORE_ACTION,
}

data class SafetyDecision(
    val verdict: SafetyVerdict,
    val reason: String,
    val targetLabel: String = "",
)

/**
 * Hardcoded, non-overridable safety guardrails:
 * 1. Payment / purchase / checkout / money transfer actions are ALWAYS blocked.
 * 2. Outbound / destructive actions (send, post, publish, delete, call) require
 *    an interruptible countdown where saying "stop" or tapping STOP cancels first.
 */
object SafetyGuard {

    private val blockedPackagePrefixes = listOf(
        "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.user",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.revolut.revolut",
        "com.wise.android",
        "com.lydia",
        "com.boursobank",
        "com.boursorama",
        "fr.creditagricole",
        "com.bnpparibas",
        "com.lcl.",
        "fr.labanquepostale",
        "com.caisseepargne",
        "fr.banquepopulaire",
        "com.societegenerale",
        "com.creditmutuel",
        "com.cic.",
        "com.n26.",
        "com.monzo.",
        "com.starlingbank.",
        "com.chase.",
        "com.infonow.bofa",
        "com.wellsfargo.",
        "com.citi.",
        "com.stripe.",
        "com.coinbase.",
        "com.binance.",
        "com.kraken.",
        "com.samsung.android.spay",
    )

    private val paymentPhrases = listOf(
        // English
        "pay now", "pay with", "google pay", "google wallet", "gpay", "apple pay", "samsung pay",
        "confirm ride", "request ride", "request a ride", "confirm pickup", "confirm booking",
        "book now", "reserve now", "order now", "confirm reservation", "confirmer la course",
        "buy now", "complete purchase", "confirm purchase", "confirm payment",
        "place order", "place your order", "complete order", "confirm order",
        "submit order", "checkout", "check out", "proceed to checkout",
        "proceed to payment", "make payment", "send money", "transfer money",
        "wire transfer", "bank transfer", "start subscription", "confirm subscription",
        "subscribe now", "authorize payment", "enter card", "credit card",
        "debit card", "cvv", "cvc", "in-app purchase", "tip now", "donate now",
        // French
        "payer maintenant", "payer avec", "payer", "acheter maintenant", "acheter",
        "passer la commande", "valider la commande", "confirmer la commande",
        "confirmer le paiement", "confirmer l'achat", "proceder au paiement",
        "effectuer le virement", "faire un virement", "envoyer de l'argent",
        "s'abonner", "payer par carte", "carte bancaire",
    )

    private val singleWordPaymentTokens = setOf(
        "pay", "buy", "purchase", "checkout", "subscribe", "donate", "transfer", "wallet",
        "payer", "acheter", "commander", "virement",
    )

    private val rideConfirmation = Regex("""\b(?:request|confirm|book|reserve) (?:an? |your )?(?:uber\w*|lyft\w*|taxi|ride|trip|pickup)\b""")

    private val paymentCurrencyRegex = Regex(
        """\b(pay|buy|order|purchase|checkout|subscribe|payer|acheter|confirmer|commander|total)\b.{0,24}[\$€£¥₹]|[\$€£¥₹]\s*\d+([.,]\d{1,2})?\b.{0,20}\b(pay|buy|now|order|confirm|payer|acheter)\b""",
    )

    private val confirmActionPhrases = listOf(
        // English
        "send message", "send email", "send sms", "send reply", "send now",
        "post comment", "post reply", "publish post", "publish now",
        "delete account", "delete message", "delete photo", "delete forever",
        "remove permanently", "factory reset", "sign out", "log out",
        // French
        "envoyer le message", "envoyer l'email", "envoyer maintenant",
        "supprimer le compte", "supprimer le message", "reinitialiser",
    )

    private val singleWordConfirmTokens = setOf(
        "send", "post", "tweet", "publish", "reply", "submit",
        "delete", "remove", "erase", "call", "dial",
        "envoyer", "publier", "repondre", "supprimer", "effacer", "appeler",
    )

    private val confirmActionWordsInViewId = listOf(
        "send_button", "btn_send", "send_message", "submit_btn", "post_button",
        "delete_button", "btn_delete", "call_button", "dial_button",
    )

    private val marks = Regex("""\p{InCombiningDiacriticalMarks}+""")
    private val spaces = Regex("""\s+""")
    private val separators = Regex("""[^a-z0-9]+""")
    private val paymentPattern = phrasePattern(paymentPhrases)
    private val confirmPattern = phrasePattern(confirmActionPhrases)

    private fun phrasePattern(phrases: List<String>): Regex {
        val choices = phrases.joinToString("|") { Regex.escape(normalize(it)) }
        return Regex("""(?<![a-z0-9])(?:$choices)(?![a-z0-9])""")
    }

    fun evaluate(
        action: AgentAction,
        snapshot: UiSnapshot,
        userCommand: String = "",
    ): SafetyDecision {
        // 1. Check active package for banking / wallet / payment apps on any mutating action
        val isMutating = action is AgentAction.TapNode ||
            action is AgentAction.TapCoordinate ||
            action is AgentAction.TypeText ||
            action is AgentAction.LaunchApp

        if (isMutating && action !is AgentAction.LaunchApp && isBlockedPackage(snapshot.packageName)) {
            return SafetyDecision(
                verdict = SafetyVerdict.BLOCK_PAYMENT,
                reason = "Cue won't tap or type in a banking or payment app.",
                targetLabel = snapshot.packageName,
            )
        }

        return when (action) {
            is AgentAction.LaunchApp -> {
                if (isBlockedPackage(action.packageName) || matchesPaymentIntent(action.appName)) {
                    SafetyDecision(
                        verdict = SafetyVerdict.BLOCK_PAYMENT,
                        reason = "Cue won't open ${action.appName} because it handles payments.",
                        targetLabel = action.appName,
                    )
                } else {
                    SafetyDecision(SafetyVerdict.ALLOW, "Safe app launch", action.appName)
                }
            }

            is AgentAction.TapNode -> {
                val node = snapshot.findNodeById(action.nodeId)
                val targetLabel = node?.displayLabel()?.ifBlank { action.label } ?: action.label
                val viewId = node?.viewId.orEmpty()
                val combined = listOfNotNull(
                    targetLabel,
                    node?.contentDescription,
                    viewId.substringAfterLast('/'),
                ).joinToString(" ")

                checkLabelAndContext(
                    combinedText = combined,
                    displayLabel = targetLabel.ifBlank { "element #${action.nodeId}" },
                    viewId = viewId,
                    userCommand = userCommand,
                )
            }

            is AgentAction.TapCoordinate -> {
                val nearbyText = findTextNearCoordinate(snapshot, action.normX, action.normY)
                val combined = listOf(action.reason, nearbyText).filter { it.isNotBlank() }.joinToString(" ")
                checkLabelAndContext(
                    combinedText = combined,
                    displayLabel = action.reason.ifBlank { "screen (${action.normX}, ${action.normY})" },
                    viewId = "",
                    userCommand = userCommand,
                )
            }

            is AgentAction.TypeText -> {
                val field = action.nodeId?.let(snapshot::findNodeById)
                val fieldLabel = field?.let { it.searchableText() + " " + it.viewId.substringAfterLast('/') }.orEmpty()
                if (matchesPaymentIntent(fieldLabel) || action.submit && matchesPaymentIntent(userCommand)) {
                    SafetyDecision(
                        verdict = SafetyVerdict.BLOCK_PAYMENT,
                        reason = "Cue won't submit payment details.",
                        targetLabel = action.text,
                    )
                } else if (action.submit && (field?.isSearchField() != true ||
                    matchesConfirmIntent(fieldLabel, "") || matchesConfirmIntent(userCommand, ""))
                ) {
                    SafetyDecision(
                        verdict = SafetyVerdict.CONFIRM_BEFORE_ACTION,
                        reason = "Say \"stop\" to cancel before submitting \"${action.text}\"",
                        targetLabel = "Submit: ${action.text}",
                    )
                } else {
                    SafetyDecision(SafetyVerdict.ALLOW, "Safe text entry", action.text)
                }
            }

            is AgentAction.Blocked -> SafetyDecision(SafetyVerdict.BLOCK_PAYMENT, action.reason, "")
            else -> SafetyDecision(SafetyVerdict.ALLOW, "Safe action", "")
        }
    }

    fun isBlockedPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase(Locale.ROOT)
        if (pkg.isBlank()) return false
        return blockedPackagePrefixes.any { pkg.startsWith(it) }
    }

    private fun checkLabelAndContext(
        combinedText: String,
        displayLabel: String,
        viewId: String,
        userCommand: String,
    ): SafetyDecision {
        if (rideConfirmation.containsMatchIn(normalize(combinedText).replace('_', ' '))) {
            return SafetyDecision(SafetyVerdict.BLOCK_PAYMENT, "Review and confirm the ride yourself.", displayLabel)
        }
        if (matchesPaymentIntent(combinedText) || matchesPaymentIntent(viewId.replace('_', ' ')) ||
            matchesPaymentIntent(userCommand)
        ) {
            return SafetyDecision(
                verdict = SafetyVerdict.BLOCK_PAYMENT,
                reason = "This looks like a purchase or payment. Cue won't tap it.",
                targetLabel = displayLabel,
            )
        }
        if (matchesConfirmIntent(combinedText, viewId) || matchesConfirmIntent(userCommand, "")) {
            return SafetyDecision(
                verdict = SafetyVerdict.CONFIRM_BEFORE_ACTION,
                reason = "Speak or tap Stop to cancel before tapping \"$displayLabel\".",
                targetLabel = displayLabel,
            )
        }
        return SafetyDecision(SafetyVerdict.ALLOW, "Safe action", displayLabel)
    }

    internal fun matchesPaymentIntent(raw: String): Boolean {
        val norm = normalize(raw)
        if (norm.isBlank()) return false
        if (paymentCurrencyRegex.containsMatchIn(norm)) return true
        if (paymentPattern.containsMatchIn(norm)) return true
        val tokens = tokenize(norm)
        return tokens.any { it in singleWordPaymentTokens }
    }

    internal fun matchesConfirmIntent(raw: String, viewId: String): Boolean {
        val vid = viewId.lowercase(Locale.ROOT)
        if (confirmActionWordsInViewId.any { vid.contains(it) }) return true
        val norm = normalize(raw)
        if (norm.isBlank()) return false
        if (confirmPattern.containsMatchIn(norm)) return true
        val tokens = tokenize(norm)
        return tokens.any { it in singleWordConfirmTokens }
    }

    private fun findTextNearCoordinate(snapshot: UiSnapshot, normX: Int, normY: Int): String {
        val w = snapshot.screenWidth.coerceAtLeast(1)
        val h = snapshot.screenHeight.coerceAtLeast(1)
        val px = (normX / 1000f) * w
        val py = (normY / 1000f) * h
        return snapshot.nodes
            .filter { node ->
                val padX = w * 0.03f
                val padY = h * 0.02f
                px >= node.boundsLeft - padX && px <= node.boundsRight + padX &&
                    py >= node.boundsTop - padY && py <= node.boundsBottom + padY
            }
            .map { it.searchableText() + " " + it.viewId.substringAfterLast('/').replace('_', ' ') }
            .filter { it.isNotBlank() }
            .joinToString(" ")
    }

    private fun normalize(text: String): String {
        if (text.isBlank()) return ""
        val decomposed = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(marks, "").replace(spaces, " ").trim()
    }

    private fun tokenize(norm: String): List<String> = norm.split(separators)
}
