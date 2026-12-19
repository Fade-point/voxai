package com.voxai.local.core.safety

import com.voxai.local.core.text.Utterance
import com.voxai.local.core.tree.UiNode

/**
 * OTP, 2FA, CAPTCHA, and biometric challenge detection.
 *
 * When a challenge is on screen, VoxAI hands control back instead of tapping,
 * typing, or sending Enter.
 */
object VerificationHandback {
    const val STATUS = "Verification needed — please finish on screen"

    val AUTOFILL_HINTS: Set<String> = setOf(
        "smsotp",
        "sms_otp",
        "2faappotp",
        "2fa_app_otp",
        "otp",
        "one-time code",
        "onetimecode",
    )

    private val PHRASES = listOf(
        "one time code",
        "one-time code",
        "onetime code",
        "verification code",
        "2 step verification",
        "2-step verification",
        "two step verification",
        "two-step verification",
        "security code",
        "captcha",
        "verify it's you",
        "verify its you",
        "verify it is you",
        "enter the code",
        "sms code",
        "authenticator code",
        "authentication code",
        "confirm it's you",
    )

    private val BIOMETRIC_PACKAGES = listOf(
        "com.android.systemui",
        "com.samsung.android.biometrics",
        "com.samsung.android.bio",
        "com.google.android.gms",
    )

    /** True when [roots] or [packageName] look like a verification challenge. */
    fun detected(roots: List<UiNode>, packageName: String = ""): Boolean {
        if (biometricWindow(packageName, roots)) return true
        return flatten(roots).any { node -> matchesNode(node) }
    }

    /** True when this node itself is an OTP / verification control. */
    fun matchesNode(node: UiNode): Boolean {
        val blob = Utterance.normalize(
            listOf(node.text, node.contentDescription, node.hintText, node.viewId.substringAfterLast('/'), node.className)
                .joinToString(" "),
        )
        if (blob.isEmpty()) return false
        if (PHRASES.any { phrase -> blob.contains(Utterance.normalize(phrase)) }) return true
        if (AUTOFILL_HINTS.any { hint -> blob.contains(hint.replace('_', ' ')) || blob.contains(hint) }) return true
        val id = node.viewId.lowercase()
        if (id.contains("otp") || id.contains("captcha") || id.contains("sms_code") || id.contains("verification")) {
            return true
        }
        if (node.focused && node.editable && looksLikeOtpField(node, blob)) return true
        return false
    }

    private fun looksLikeOtpField(node: UiNode, blob: String): Boolean {
        if (blob.contains("code") || blob.contains("otp") || blob.contains("pin")) return true
        val klass = node.inputType and ActionGuards.TYPE_MASK_CLASS
        return klass == ActionGuards.TYPE_CLASS_NUMBER && node.hintText.isNotBlank()
    }

    private fun biometricWindow(packageName: String, roots: List<UiNode>): Boolean {
        val pkg = packageName.lowercase()
        val biometricPkg = BIOMETRIC_PACKAGES.any { pkg == it || pkg.startsWith("$it.") }
        val blob = flatten(roots).joinToString(" ") { node ->
            "${node.className} ${node.text} ${node.contentDescription} ${node.hintText}"
        }
        val normalized = Utterance.normalize(blob)
        val biometricText = normalized.contains("biometric") ||
            normalized.contains("fingerprint") ||
            normalized.contains("face unlock") ||
            normalized.contains("verify it s you") ||
            normalized.contains("verify it's you")
        if (biometricPkg && biometricText) return true
        return flatten(roots).any { node ->
            node.className.contains("Biometric", ignoreCase = true) ||
                node.className.contains("Fingerprint", ignoreCase = true)
        }
    }

    private fun flatten(nodes: List<UiNode>): List<UiNode> {
        val out = mutableListOf<UiNode>()
        fun walk(node: UiNode) {
            out += node
            node.children.forEach(::walk)
        }
        nodes.forEach(::walk)
        return out
    }
}
