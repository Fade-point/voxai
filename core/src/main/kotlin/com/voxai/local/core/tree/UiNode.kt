package com.voxai.local.core.tree

/** Screen rectangle in pixels. [contains] uses a half-open range on the right and bottom. */
data class RectI(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = left + width / 2
    val centerY: Int get() = top + height / 2
    val area: Int get() = width * height

    /** True when the point is inside, excluding the right and bottom edges. */
    fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
}

/**
 * Snapshot of one accessibility node.
 *
 * Password nodes are stored with empty [text] and [contentDescription]. [label]
 * prefers text, then the content description, then the view-id tail.
 */
data class UiNode(
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val viewId: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val password: Boolean = false,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val bounds: RectI = RectI(0, 0, 0, 0),
    val children: List<UiNode> = emptyList(),
) {
    val label: String
        get() = when {
            text.isNotBlank() -> text
            contentDescription.isNotBlank() -> contentDescription
            else -> viewId.substringAfterLast('/')
        }
}
