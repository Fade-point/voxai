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

    /** True when this rectangle shares any pixel with [other]. */
    fun intersects(other: RectI): Boolean {
        return left < other.right && right > other.left && top < other.bottom && bottom > other.top
    }

    /** True when [inner] sits entirely inside this rectangle. */
    fun covers(inner: RectI): Boolean {
        return inner.left >= left && inner.top >= top && inner.right <= right && inner.bottom <= bottom
    }
}

/**
 * Snapshot of one accessibility node.
 *
 * Password and [sensitive] nodes are stored with empty [text] and
 * [contentDescription]. [label] prefers text, then the content description,
 * then the view-id tail.
 */
data class UiNode(
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val viewId: String = "",
    val hintText: String = "",
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val password: Boolean = false,
    val sensitive: Boolean = false,
    val enabled: Boolean = true,
    val focused: Boolean = false,
    val visible: Boolean = true,
    val inputType: Int = 0,
    val bounds: RectI = RectI(0, 0, 0, 0),
    val children: List<UiNode> = emptyList(),
) {
    val label: String
        get() = when {
            text.isNotBlank() -> text
            contentDescription.isNotBlank() -> contentDescription
            hintText.isNotBlank() -> hintText
            else -> viewId.substringAfterLast('/')
        }

    /** Password, API 34+ accessibility-data-sensitive, or a private input type. */
    val privateField: Boolean get() = password || sensitive
}
