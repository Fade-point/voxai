package com.voxai.local.core.tree

import com.voxai.local.core.safety.ActionRisk
import com.voxai.local.core.safety.SafetyGuard
import com.voxai.local.core.text.Utterance

/** Result of a tree search. [Blocked] must not fall through to a gesture. */
sealed class TreeMatch {
    data class Click(val node: UiNode) : TreeMatch()
    data class FocusText(val node: UiNode) : TreeMatch()
    data class Annotate(val node: UiNode) : TreeMatch()
    data class Read(val lines: List<String>) : TreeMatch()
    data class None(val reason: String) : TreeMatch()
    data class Blocked(val reason: String) : TreeMatch()
}

/**
 * Finds a control in an [UiNode] snapshot.
 *
 * Scores at or above [MATCH_THRESHOLD] (60) compete. Two different centers
 * with the same best score are ambiguous and are not clicked. A text node
 * that is not itself clickable can resolve to a clickable ancestor that
 * contains its center.
 */
class UiTreeMatcher(
    private val safety: SafetyGuard = SafetyGuard(),
) {
    /** Best clickable control for [query], or none, ambiguous, or blocked. */
    fun matchClick(roots: List<UiNode>, query: String): TreeMatch {
        val winner = best(roots, query) ?: return TreeMatch.None("not found")
        if (winner is Selection.Ambiguous) return TreeMatch.None("ambiguous")
        val picked = winner as Selection.Hit
        blocked(picked.node)?.let { return it }
        val target = clickableTarget(picked) ?: return TreeMatch.None("not clickable")
        blocked(target)?.let { return it }
        if (!target.enabled) return TreeMatch.None("disabled")
        return TreeMatch.Click(target)
    }

    /** Node to highlight for "where is". Does not require the node to be clickable. */
    fun matchAnnotate(roots: List<UiNode>, query: String): TreeMatch {
        val winner = best(roots, query) ?: return TreeMatch.None("not found")
        if (winner is Selection.Ambiguous) return TreeMatch.None("ambiguous")
        val node = (winner as Selection.Hit).node
        blocked(node)?.let { return it }
        return TreeMatch.Annotate(node)
    }

    /**
     * Editable field for typing. A null [query] uses the focused field, else the first.
     * Password fields are [TreeMatch.Blocked] and are never returned as a focus target.
     */
    fun matchEdit(roots: List<UiNode>, query: String?): TreeMatch {
        val candidates = flatten(roots).map { it.node }.filter { it.editable && it.enabled }
        if (candidates.isEmpty()) return TreeMatch.None("no editable field")
        if (candidates.all { it.privateField }) return TreeMatch.Blocked("password field")
        val usable = candidates.filter { !it.privateField }
        if (query.isNullOrBlank()) {
            val focused = usable.firstOrNull { it.focused } ?: usable.first()
            blocked(focused)?.let { return it }
            return TreeMatch.FocusText(focused)
        }
        val winner = bestHolders(usable.map { UiNodeHolder(it) }, query) ?: return TreeMatch.None("not found")
        if (winner is Selection.Ambiguous) return TreeMatch.None("ambiguous")
        val node = (winner as Selection.Hit).node
        if (node.privateField) return TreeMatch.Blocked("password field")
        blocked(node)?.let { return it }
        if (!node.editable) return TreeMatch.None("not editable")
        return TreeMatch.FocusText(node)
    }

    /** Up to [MAX_READ_LINES] distinct non-password text lines, in tree order. */
    fun read(roots: List<UiNode>): TreeMatch.Read {
        val lines = flatten(roots)
            .map { it.node }
            .filter { !it.privateField && it.text.isNotBlank() }
            .map { it.text.trim() }
            .distinct()
            .take(MAX_READ_LINES)
        return TreeMatch.Read(lines)
    }

    /** Smallest node whose bounds contain the pixel. Used to re-check a vision tap. */
    fun hitTest(roots: List<UiNode>, x: Int, y: Int): UiNode? {
        return flatten(roots)
            .map { it.node }
            .filter { it.bounds.area > 0 && it.bounds.contains(x, y) }
            .minByOrNull { it.bounds.area }
    }

    private fun blocked(node: UiNode): TreeMatch.Blocked? {
        return if (safety.assessNode(node) == ActionRisk.BLOCK) {
            TreeMatch.Blocked("sensitive control")
        } else {
            null
        }
    }

    private fun clickableTarget(hit: Selection.Hit): UiNode? {
        if (hit.node.clickable && hit.node.enabled) return hit.node
        return hit.ancestors.lastOrNull { ancestor ->
            ancestor.clickable && ancestor.enabled && ancestor.bounds.contains(hit.node.bounds.centerX, hit.node.bounds.centerY)
        }
    }

    private fun best(roots: List<UiNode>, query: String): Selection? {
        return selectRanked(flatten(roots), query)
    }

    private fun selectRanked(nodes: List<Flat>, query: String): Selection? {
        val ranked = nodes.map { it to score(it.node, query) }.filter { it.second >= MATCH_THRESHOLD }
        if (ranked.isEmpty()) return null
        val bestScore = ranked.maxOf { it.second }
        val top = ranked.filter { it.second == bestScore }
        val distinct = top.distinctBy { it.first.node.bounds.centerX to it.first.node.bounds.centerY }
        if (distinct.size > 1) return Selection.Ambiguous
        val winner = top.first().first
        return Selection.Hit(winner.node, winner.ancestors)
    }

    private fun bestHolders(holders: List<UiNodeHolder>, query: String): Selection? {
        val flats = holders.map { Flat(it.node, emptyList()) }
        return selectRanked(flats, query)
    }

    private fun score(node: UiNode, query: String): Int {
        val q = Utterance.normalize(query)
        if (q.isEmpty()) return 0
        val text = Utterance.normalize(node.text)
        val desc = Utterance.normalize(node.contentDescription)
        val id = Utterance.normalize(node.viewId.substringAfterLast('/').replace('_', ' '))
        var score = 0
        if (text.isNotEmpty() && text == q) score = maxOf(score, 100)
        if (desc.isNotEmpty() && desc == q) score = maxOf(score, 96)
        if (id.isNotEmpty() && id == q) score = maxOf(score, 90)
        if (text.isNotEmpty() && (text.contains(q) || (q.contains(text) && text.length > 2))) score = maxOf(score, 70)
        if (desc.isNotEmpty() && desc.contains(q)) score = maxOf(score, 66)
        val queryTokens = q.split(' ').filter { it.length > 1 }.toSet()
        val nodeTokens = "$text $desc $id".split(' ').filter { it.length > 1 }.toSet()
        if (queryTokens.isNotEmpty() && queryTokens.all { it in nodeTokens }) score = maxOf(score, 60)
        if (node.clickable) score += 3
        if (!node.enabled) score -= 20
        return score
    }

    private fun flatten(nodes: List<UiNode>, ancestors: List<UiNode> = emptyList()): List<Flat> {
        val out = mutableListOf<Flat>()
        for (node in nodes) {
            out += Flat(node, ancestors)
            out += flatten(node.children, ancestors + node)
        }
        return out
    }

    private data class Flat(val node: UiNode, val ancestors: List<UiNode>)
    private data class UiNodeHolder(val node: UiNode)

    private sealed class Selection {
        data class Hit(val node: UiNode, val ancestors: List<UiNode>) : Selection()
        data object Ambiguous : Selection()
    }

    companion object {
        const val MATCH_THRESHOLD = 60
        const val MAX_READ_LINES = 40
    }
}
