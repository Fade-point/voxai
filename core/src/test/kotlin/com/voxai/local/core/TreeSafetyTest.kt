package com.voxai.local.core

import com.voxai.local.core.safety.ActionRisk
import com.voxai.local.core.safety.SafetyGuard
import com.voxai.local.core.tree.RectI
import com.voxai.local.core.tree.TreeMatch
import com.voxai.local.core.tree.UiNode
import com.voxai.local.core.tree.UiTreeMatcher
import com.voxai.local.core.vision.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeSafetyTest {
    private val matcher = UiTreeMatcher()
    private val safety = SafetyGuard()

    @Test
    fun clicksContentDescriptionAndClickableAncestor() {
        val search = UiNode(contentDescription = "Search", clickable = true, bounds = RectI(0, 0, 48, 48))
        val click = matcher.matchClick(listOf(search), "search")
        assertTrue(click is TreeMatch.Click)

        val child = UiNode(text = "Inbox", bounds = RectI(10, 10, 80, 30))
        val parent = UiNode(clickable = true, bounds = RectI(0, 0, 100, 40), children = listOf(child))
        val nested = matcher.matchClick(listOf(parent), "Inbox")
        assertTrue(nested is TreeMatch.Click)
        assertTrue((nested as TreeMatch.Click).node.clickable)
        assertEquals(parent.bounds, nested.node.bounds)
    }

    @Test
    fun ambiguousPasswordPaymentAndRead() {
        val saves = UiNode(
            children = listOf(
                UiNode(text = "Save", clickable = true, bounds = RectI(0, 0, 100, 40)),
                UiNode(text = "Save", clickable = true, bounds = RectI(0, 80, 100, 120)),
            ),
        )
        val ambiguous = matcher.matchClick(listOf(saves), "Save")
        assertTrue(ambiguous is TreeMatch.None)
        assertTrue((ambiguous as TreeMatch.None).reason.contains("ambiguous"))

        val password = UiNode(contentDescription = "Password", password = true, editable = true, bounds = RectI(0, 0, 200, 40))
        assertTrue(matcher.matchEdit(listOf(password), null) is TreeMatch.Blocked)

        val pay = UiNode(text = "Confirm payment", clickable = true, bounds = RectI(0, 0, 180, 48))
        assertTrue(matcher.matchClick(listOf(pay), "confirm payment") is TreeMatch.Blocked)

        val send = UiNode(text = "Send", clickable = true, bounds = RectI(0, 0, 80, 40))
        assertTrue(matcher.matchClick(listOf(send), "Send") is TreeMatch.Click)
        assertEquals(ActionRisk.CONFIRM, safety.assessNode(send))

        val secret = UiNode(text = "secret", password = true, bounds = RectI(0, 0, 10, 10))
        val hello = UiNode(text = "Hello", bounds = RectI(0, 20, 40, 40))
        val read = matcher.read(listOf(UiNode(children = listOf(secret, hello))))
        assertEquals(listOf("Hello"), read.lines)
        assertFalse(read.lines.any { it.contains("secret") })
    }

    @Test
    fun annotationAndHitTest() {
        val mic = UiNode(text = "Mic", bounds = RectI(20, 20, 60, 60))
        val annotated = matcher.matchAnnotate(listOf(mic), "Mic")
        assertTrue(annotated is TreeMatch.Annotate)
        val pay = UiNode(text = "Pay", clickable = true, bounds = RectI(0, 0, 40, 40))
        assertTrue(matcher.matchAnnotate(listOf(pay), "Pay") is TreeMatch.Blocked)

        val child = UiNode(text = "Icon", bounds = RectI(10, 10, 30, 30))
        val parent = UiNode(text = "Row", bounds = RectI(0, 0, 200, 80), children = listOf(child))
        assertEquals("Icon", matcher.hitTest(listOf(parent), 15, 15)?.text)
    }

    @Test
    fun packageAndKeywordGuardrails() {
        assertTrue(safety.isSensitivePackage("com.samsung.android.spay"))
        assertTrue(safety.isSensitivePackage("com.example.banking.app"))
        assertFalse(safety.isSensitivePackage("com.android.chrome"))
        assertTrue(safety.isBlockedAppName("Google Pay"))
        assertFalse(safety.isBlockedAppName("Clock"))
        assertEquals(ActionRisk.BLOCK, safety.assessContext("com.paypal.android.p2pmobile", secureWindow = false))
        assertEquals(ActionRisk.BLOCK, safety.assessContext("com.android.chrome", secureWindow = true))
        assertEquals(ActionRisk.ALLOW, safety.assessContext("com.android.chrome", secureWindow = false))
        assertTrue(safety.allowsEscape(ParsedCommandBack()))
        assertFalse(safety.isPayment("playback"))
        assertTrue(safety.isPayment("confirm payment"))
        assertTrue(safety.isIrreversible("send"))
        assertEquals(ActionRisk.BLOCK, safety.assessTool(ToolCall(name = "type", text = "my pin is 1234")))
        assertEquals(ActionRisk.CONFIRM, safety.assessTool(ToolCall(name = "type", text = "send the note")))
        assertEquals(ActionRisk.ALLOW, safety.assessTool(ToolCall(name = "answer", text = "I will not pay")))
        assertEquals(safety.refusalMessage(), SafetyGuard.REFUSAL)
    }

    private fun ParsedCommandBack() = com.voxai.local.core.command.ParsedCommand.Back
}
