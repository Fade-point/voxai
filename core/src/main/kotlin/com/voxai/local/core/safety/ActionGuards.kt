package com.voxai.local.core.safety

import com.voxai.local.core.text.Utterance
import com.voxai.local.core.tree.UiNode

/** Why automated input or a tap was refused. */
enum class GuardBlock {
    NONE,
    PASSWORD,
    SENSITIVE_NODE,
    PERMISSION_OR_INSTALLER,
    KEYGUARD,
    ENTER_TO_SEND,
}

/**
 * Hard refusals for automated taps, typing, and Enter-to-Send.
 *
 * Password fields, API 34+ accessibility-data-sensitive nodes, private input
 * types, permission-controller and package-installer windows, and a locked
 * screen all refuse. Enter / `IME_ACTION_SEND` is blocked on sensitive actions.
 */
object ActionGuards {
    const val IME_ACTION_SEND = 4
    const val IME_ACTION_GO = 2
    const val IME_ACTION_DONE = 6
    const val IME_MASK_ACTION = 0x000000ff

    const val TYPE_MASK_CLASS = 0x0000000f
    const val TYPE_MASK_VARIATION = 0x00000ff0
    const val TYPE_CLASS_TEXT = 0x00000001
    const val TYPE_CLASS_NUMBER = 0x00000002
    const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
    const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
    const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
    const val TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010
    const val TYPE_TEXT_VARIATION_WEB_EDIT_TEXT = 0x000000a0

    val INSTALLER_PACKAGES: Set<String> = setOf(
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.samsung.android.packageinstaller",
        "com.samsung.android.permissioncontroller",
        "com.android.packageinstaller.permission.ui",
    )

    /** True for password and other private [android.text.InputType] values. */
    fun isPrivateInputType(inputType: Int): Boolean {
        if (inputType == 0) return false
        val klass = inputType and TYPE_MASK_CLASS
        val variation = inputType and TYPE_MASK_VARIATION
        if (klass == TYPE_CLASS_TEXT) {
            return variation == TYPE_TEXT_VARIATION_PASSWORD ||
                variation == TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == TYPE_TEXT_VARIATION_WEB_PASSWORD
        }
        if (klass == TYPE_CLASS_NUMBER) {
            return variation == TYPE_NUMBER_VARIATION_PASSWORD
        }
        return false
    }

    /** True for permission-controller and package-installer packages. */
    fun isInstallerPackage(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg in INSTALLER_PACKAGES) return true
        return pkg.contains("permissioncontroller") || pkg.contains("packageinstaller")
    }

    /** Refusal for acting on [node] in [packageName] while the keyguard state is [keyguardLocked]. */
    fun blockNode(node: UiNode, packageName: String, keyguardLocked: Boolean): GuardBlock {
        if (keyguardLocked) return GuardBlock.KEYGUARD
        if (isInstallerPackage(packageName)) return GuardBlock.PERMISSION_OR_INSTALLER
        if (node.password || isPrivateInputType(node.inputType)) return GuardBlock.PASSWORD
        if (node.sensitive) return GuardBlock.SENSITIVE_NODE
        return GuardBlock.NONE
    }

    /** Window-level refusal before any tap or type. */
    fun blockWindow(packageName: String, keyguardLocked: Boolean): GuardBlock {
        if (keyguardLocked) return GuardBlock.KEYGUARD
        if (isInstallerPackage(packageName)) return GuardBlock.PERMISSION_OR_INSTALLER
        return GuardBlock.NONE
    }

    /**
     * True when Enter or `IME_ACTION_SEND` must not be sent.
     * Sensitive screens, password fields, and send/submit wording all block it.
     */
    fun blocksEnterToSend(
        imeAction: Int,
        node: UiNode?,
        packageName: String,
        keyguardLocked: Boolean,
        actionText: String = "",
    ): Boolean {
        if (blockWindow(packageName, keyguardLocked) != GuardBlock.NONE) return true
        if (node != null && blockNode(node, packageName, keyguardLocked) != GuardBlock.NONE) return true
        val action = imeAction and IME_MASK_ACTION
        val sendAction = action == IME_ACTION_SEND
        val blob = Utterance.normalize(
            listOfNotNull(actionText, node?.text, node?.contentDescription, node?.hintText, node?.viewId).joinToString(" "),
        )
        val sensitiveWording = blob.contains("send") || blob.contains("submit") || blob.contains("post")
        return sendAction || sensitiveWording
    }

    /** True when typed text itself submits with Enter. */
    fun typedTextSubmits(text: String): Boolean = text.contains('\n') || text.contains('\r')

    /**
     * Block typing only when the text would submit Enter-to-Send.
     * Harmless prose that merely contains "send" is allowed.
     */
    fun blocksTypedSubmit(
        text: String,
        imeAction: Int,
        node: UiNode?,
        packageName: String,
        keyguardLocked: Boolean,
    ): Boolean {
        if (!typedTextSubmits(text)) return false
        return blocksEnterToSend(imeAction, node, packageName, keyguardLocked, text)
    }

    /** True when [committed] matches [expected] after a set-text or InputConnection write. */
    fun readbackMatches(expected: String, committed: String): Boolean {
        if (expected.isEmpty()) return committed.isEmpty()
        return committed == expected || committed.contains(expected)
    }
}
