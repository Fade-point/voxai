package com.voxai.local.core.tree

/** Kind of an accessibility window. Names, not platform constants. */
enum class WindowKind {
    APPLICATION,
    INPUT_METHOD,
    SYSTEM,
    ACCESSIBILITY_OVERLAY,
    OTHER,
}

/** One window as the tree assembler sees it. Higher [layer] is closer to the user. */
data class WindowLayer(
    val id: Int,
    val layer: Int,
    val kind: WindowKind,
    val bounds: RectI,
    val opaque: Boolean,
    val packageName: String,
    val root: WalkNode?,
)

/**
 * Platform-neutral node used while walking a live tree.
 *
 * [identity] is unique within one walk and is the cycle-guard key.
 */
data class WalkNode(
    val identity: Int,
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
    val children: List<WalkNode> = emptyList(),
)

/**
 * Multi-window tree assembly.
 *
 * Windows are visited topmost-first. Opaque covering bounds skip occluded
 * nodes. Depth, node count, and identity cycles are capped. Nodes smaller
 * than 5 px, invisible, or off-screen are omitted; their surviving children
 * are promoted. Password and sensitive text is blanked.
 */
object TreeWalk {
    const val MAX_DEPTH = 24
    const val MAX_NODES = 400
    const val MIN_PX = 5

    fun assemble(windows: List<WindowLayer>, screen: RectI): List<UiNode> {
        val ordered = windows.sortedByDescending { it.layer }
        val covering = mutableListOf<RectI>()
        val roots = mutableListOf<UiNode>()
        val budget = intArrayOf(MAX_NODES)
        for (window in ordered) {
            if (window.kind == WindowKind.ACCESSIBILITY_OVERLAY) continue
            val root = window.root ?: continue
            val assembled = snapshot(
                node = root,
                depth = 0,
                budget = budget,
                screen = screen,
                covering = covering,
                visited = HashSet(),
            )
            if (assembled != null) roots += assembled
            if (window.opaque && window.bounds.area > 0) covering += window.bounds
        }
        return roots
    }

    /** True when [node] should be omitted from the UI tree. */
    fun omit(node: WalkNode, screen: RectI, covering: List<RectI>): Boolean {
        if (!node.visible) return true
        if (node.bounds.width < MIN_PX || node.bounds.height < MIN_PX) return true
        if (screen.area > 0 && !node.bounds.intersects(screen)) return true
        val centerCovered = covering.any { cover -> cover.contains(node.bounds.centerX, node.bounds.centerY) }
        return centerCovered
    }

    private fun snapshot(
        node: WalkNode,
        depth: Int,
        budget: IntArray,
        screen: RectI,
        covering: List<RectI>,
        visited: MutableSet<Int>,
    ): UiNode? {
        if (depth > MAX_DEPTH || budget[0] <= 0) return null
        if (!visited.add(node.identity)) return null
        budget[0]--
        val children = ArrayList<UiNode>()
        for (child in node.children) {
            val kept = snapshot(child, depth + 1, budget, screen, covering, visited) ?: continue
            children += kept
        }
        if (omit(node, screen, covering)) {
            return when (children.size) {
                0 -> null
                1 -> children[0]
                else -> UiNode(bounds = node.bounds, children = children, visible = node.visible)
            }
        }
        val privateField = node.password || node.sensitive
        return UiNode(
            text = if (privateField) "" else node.text,
            contentDescription = if (privateField) "" else node.contentDescription,
            className = node.className,
            viewId = node.viewId,
            hintText = if (privateField) "" else node.hintText,
            clickable = node.clickable,
            editable = node.editable,
            password = node.password,
            sensitive = node.sensitive,
            enabled = node.enabled,
            focused = node.focused,
            visible = node.visible,
            inputType = node.inputType,
            bounds = node.bounds,
            children = children,
        )
    }
}
