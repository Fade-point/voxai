package com.voxai.local.core.safety

import com.voxai.local.core.model.Sha256
import com.voxai.local.core.tree.UiNode

/**
 * Lightweight window-generation and UI-tree hash.
 *
 * Password and sensitive node text is omitted. A mismatch between the hash
 * taken before VLM inference and the hash taken before a tap or type means
 * the screen changed and the proposed action is stale.
 */
object ScreenFingerprint {
    fun of(packageName: String, generation: Long, roots: List<UiNode>): String {
        val payload = StringBuilder()
        payload.append(packageName).append('|').append(generation)
        fun walk(node: UiNode) {
            payload.append('|')
                .append(node.bounds.left).append(',')
                .append(node.bounds.top).append(',')
                .append(node.bounds.right).append(',')
                .append(node.bounds.bottom).append(',')
                .append(node.clickable).append(',')
                .append(node.editable).append(',')
                .append(node.focused).append(',')
                .append(node.enabled).append(',')
                .append(node.viewId).append(',')
                .append(node.className)
            if (!node.privateField) {
                payload.append(',').append(node.text).append(',').append(node.contentDescription)
            }
            node.children.forEach(::walk)
        }
        roots.forEach(::walk)
        return Sha256.hex(payload.toString().toByteArray(Charsets.UTF_8))
    }

    /** True when the live screen is not the screen the model saw. */
    fun stale(before: String, after: String): Boolean = before != after
}
