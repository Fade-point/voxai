package com.voxai.local.core.safety

import com.voxai.local.core.command.ParsedCommand
import com.voxai.local.core.text.Utterance
import com.voxai.local.core.tree.UiNode
import com.voxai.local.core.vision.ToolCall

/** Allow immediately, wait five seconds, or refuse. Block wins over confirm. */
enum class ActionRisk {
    ALLOW,
    CONFIRM,
    BLOCK,
}

/**
 * Refuses payments, secrets, wallets, and banking, and confirms irreversible writes.
 *
 * Matching is on normalized word boundaries, so "playback" is not "pay".
 * The runtime does not consult [allowsEscape]; back, home, recents, and
 * notifications are still ordinary fast-path commands.
 */
class SafetyGuard {
    /** Risk of running [command] at all, before a node or a tool call is known. */
    fun assessCommand(command: ParsedCommand): ActionRisk {
        if (command is ParsedCommand.OpenApp && isBlockedAppName(command.target)) return ActionRisk.BLOCK
        val blob = commandBlob(command)
        if (isPayment(blob) || isSecret(blob)) return ActionRisk.BLOCK
        if (isIrreversible(blob)) return ActionRisk.CONFIRM
        return ActionRisk.ALLOW
    }

    /** Password nodes are always [ActionRisk.BLOCK]. Other nodes use their label and view id. */
    fun assessNode(node: UiNode): ActionRisk {
        if (node.password || node.sensitive) return ActionRisk.BLOCK
        val blob = "${node.text} ${node.contentDescription} ${node.viewId.substringAfterLast('/')}"
        if (isPayment(blob) || isSecret(blob)) return ActionRisk.BLOCK
        if (isIrreversible(blob)) return ActionRisk.CONFIRM
        return ActionRisk.ALLOW
    }

    /** Answer, navigate, and scroll are allowed here. Tap and type still pass through payment and secret checks. */
    fun assessTool(call: ToolCall): ActionRisk {
        if (call.name == "answer" || call.name == "navigate" || call.name == "scroll") return ActionRisk.ALLOW
        val blob = listOfNotNull(call.text, call.target, call.name).joinToString(" ")
        if (isPayment(blob) || isSecret(blob)) return ActionRisk.BLOCK
        if (call.name == "type" && call.text != null && isIrreversible(call.text)) return ActionRisk.CONFIRM
        return ActionRisk.ALLOW
    }

    /** [ActionRisk.BLOCK] for a `FLAG_SECURE` window or a wallet, pay, or banking package. */
    fun assessContext(packageName: String, secureWindow: Boolean): ActionRisk {
        if (secureWindow) return ActionRisk.BLOCK
        if (isSensitivePackage(packageName)) return ActionRisk.BLOCK
        return ActionRisk.ALLOW
    }

    /**
     * True for back, home, recents, and notifications.
     * Retained for tests. The accessibility runtime does not call this.
     */
    fun allowsEscape(command: ParsedCommand): Boolean = when (command) {
        ParsedCommand.Back, ParsedCommand.Home, ParsedCommand.Recents, ParsedCommand.Notifications -> true
        else -> false
    }

    /** True for [BLOCKED_PACKAGES] and for package names containing a wallet or banking fragment. */
    fun isSensitivePackage(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg in BLOCKED_PACKAGES) return true
        return PACKAGE_FRAGMENTS.any { pkg.contains(it) }
    }

    /** True when a spoken app name is a wallet, a pay app, or contains the word "bank". */
    fun isBlockedAppName(name: String): Boolean {
        val normalized = Utterance.normalize(name)
        if (BLOCKED_APP_NAMES.any { normalized == it || normalized.contains(it) }) return true
        return Regex("\\bbank\\b").containsMatchIn(normalized)
    }

    /** Spoken line when an action is blocked. Stable text; tests and the UI both use it. */
    fun refusalMessage(): String = REFUSAL

    /** Payment phrases plus whole words such as pay, buy, purchase, checkout, and transfer. */
    fun isPayment(text: String): Boolean = containsPhrase(text, PAYMENT_PHRASES) || containsWord(text, PAYMENT_WORDS)

    /** Password, passcode, PIN, OTP, and card-number wording. */
    fun isSecret(text: String): Boolean = containsPhrase(text, SECRET_PHRASES) || containsWord(text, SECRET_WORDS)

    /** Send, post, delete, submit, share, and the other words that arm the countdown. */
    fun isIrreversible(text: String): Boolean = containsWord(text, IRREVERSIBLE_WORDS)

    private fun commandBlob(command: ParsedCommand): String = when (command) {
        is ParsedCommand.OpenApp -> command.target
        is ParsedCommand.TapLabel -> command.label
        is ParsedCommand.TypeText -> command.text
        is ParsedCommand.WhereIs -> command.query
        is ParsedCommand.AskScreen -> command.question
        is ParsedCommand.MapsSearch -> command.query
        is ParsedCommand.Unknown -> command.utterance
        else -> ""
    }

    private fun containsWord(text: String, words: List<String>): Boolean {
        val normalized = Utterance.normalize(text)
        if (normalized.isEmpty()) return false
        return words.any { word ->
            Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(normalized)
        }
    }

    private fun containsPhrase(text: String, phrases: List<String>): Boolean {
        val normalized = Utterance.normalize(text)
        return phrases.any { phrase -> normalized.contains(phrase) }
    }

    companion object {
        const val REFUSAL = "I won't do that. Payments, passwords, and transfers stay manual."

        val BLOCKED_PACKAGES: Set<String> = setOf(
            "com.google.android.apps.walletnfcrel",
            "com.google.android.apps.nbu.paisa.user",
            "com.samsung.android.spay",
            "com.samsung.android.samsungpay.gear",
            "com.samsung.android.spayfw",
            "com.paypal.android.p2pmobile",
            "com.venmo",
            "com.squareup.cash",
            "com.zellepay.zelle",
            "com.samsung.android.samsungpass",
        )

        private val PACKAGE_FRAGMENTS = listOf(
            "samsungpay",
            "spay",
            "wallet",
            "paypal",
            "venmo",
            "cashapp",
            ".bank",
            "banking",
        )

        private val BLOCKED_APP_NAMES = listOf(
            "google pay",
            "gpay",
            "google wallet",
            "samsung pay",
            "samsung wallet",
            "paypal",
            "venmo",
            "cash app",
            "zelle",
            "wallet",
        )

        private val PAYMENT_PHRASES = listOf(
            "confirm payment",
            "card number",
            "one time password",
            "add to cart",
            "place order",
        )

        private val PAYMENT_WORDS = listOf(
            "pay",
            "payment",
            "buy",
            "purchase",
            "checkout",
            "transfer",
            "cvv",
            "paypal",
        )

        private val SECRET_PHRASES = listOf(
            "card number",
            "one time password",
        )

        private val SECRET_WORDS = listOf(
            "password",
            "passcode",
            "otp",
            "pin",
            "cvv",
        )

        private val IRREVERSIBLE_WORDS = listOf(
            "send",
            "post",
            "delete",
            "remove",
            "erase",
            "submit",
            "share",
            "publish",
            "discard",
        )
    }
}
