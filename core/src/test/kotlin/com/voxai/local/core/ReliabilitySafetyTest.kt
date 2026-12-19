package com.voxai.local.core

import com.voxai.local.core.safety.ActionGuards
import com.voxai.local.core.safety.ActionInterrupt
import com.voxai.local.core.safety.GuardBlock
import com.voxai.local.core.safety.InterruptReason
import com.voxai.local.core.safety.PrivacyNotice
import com.voxai.local.core.safety.ScreenFingerprint
import com.voxai.local.core.safety.TypePath
import com.voxai.local.core.safety.TypingCommit
import com.voxai.local.core.safety.VerificationHandback
import com.voxai.local.core.settle.ScreenSettleDetector
import com.voxai.local.core.settle.UiChangeKind
import com.voxai.local.core.tree.RectI
import com.voxai.local.core.tree.TreeWalk
import com.voxai.local.core.tree.UiNode
import com.voxai.local.core.tree.WalkNode
import com.voxai.local.core.tree.WindowKind
import com.voxai.local.core.tree.WindowLayer
import com.voxai.local.core.voice.SessionCap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliabilitySafetyTest {
    @Test
    fun settleWaitsForQuietAndHonorsTheHardCap() {
        val detector = ScreenSettleDetector()
        detector.onEvent(UiChangeKind.WINDOW_CONTENT, 1_000)
        assertEquals(250L, detector.remainingMs(1_000, 1_000))
        assertFalse(detector.settled(1_200, 1_000))
        assertEquals(50L, detector.remainingMs(1_200, 1_000))
        assertTrue(detector.settled(1_250, 1_000))

        detector.onEvent(UiChangeKind.WINDOW_STATE, 1_200)
        assertEquals(250L, detector.remainingMs(1_200, 1_000))
        detector.onEvent(UiChangeKind.OTHER, 1_300)
        assertEquals(150L, detector.remainingMs(1_300, 1_000))

        val busy = ScreenSettleDetector()
        var now = 0L
        while (now < 2_500L) {
            busy.onEvent(UiChangeKind.WINDOW_CONTENT, now)
            now += 100L
        }
        assertEquals(0L, busy.remainingMs(2_500L, 0L))
        assertTrue(busy.settled(2_500L, 0L))
        assertEquals(ScreenSettleDetector.QUIET_MS, 250L)
        assertEquals(ScreenSettleDetector.CAP_MS, 2_500L)

        val alreadyQuiet = ScreenSettleDetector()
        alreadyQuiet.onEvent(UiChangeKind.WINDOW_STATE, 0L)
        assertEquals(0L, alreadyQuiet.remainingMs(400L, 400L))
    }

    @Test
    fun staleHashAbortsAndUserTouchPauses() {
        val beforeTree = listOf(
            UiNode(text = "Inbox", clickable = true, bounds = RectI(0, 0, 80, 40)),
        )
        val afterTree = listOf(
            UiNode(text = "Settings", clickable = true, bounds = RectI(0, 0, 80, 40)),
        )
        val before = ScreenFingerprint.of("com.android.chrome", 3, beforeTree)
        val same = ScreenFingerprint.of("com.android.chrome", 3, beforeTree)
        val after = ScreenFingerprint.of("com.android.chrome", 4, afterTree)
        assertEquals(before, same)
        assertTrue(ScreenFingerprint.stale(before, after))

        val interrupt = ActionInterrupt()
        assertEquals(InterruptReason.NONE, interrupt.decide(before, same))
        assertEquals(InterruptReason.STALE_SCREEN, interrupt.decide(before, after))

        interrupt.onUserTouch(synthetic = true)
        assertFalse(interrupt.pausedByTouch)
        interrupt.onUserTouch(synthetic = false)
        assertTrue(interrupt.pausedByTouch)
        assertEquals(InterruptReason.USER_TOUCH, interrupt.decide(before, same))
        interrupt.clearPause()
        assertEquals(InterruptReason.NONE, interrupt.decide(before, same))
        assertEquals("The screen changed, so I didn't tap.", ActionInterrupt.STALE_STATUS)
        assertEquals("Paused — you touched the screen.", ActionInterrupt.TOUCH_STATUS)
    }

    @Test
    fun typingAndDialogGuardsRefuseSensitiveTargets() {
        val password = UiNode(password = true, editable = true, inputType = ActionGuards.TYPE_CLASS_TEXT or ActionGuards.TYPE_TEXT_VARIATION_PASSWORD)
        assertEquals(GuardBlock.PASSWORD, ActionGuards.blockNode(password, "com.android.chrome", keyguardLocked = false))
        assertTrue(ActionGuards.isPrivateInputType(ActionGuards.TYPE_CLASS_TEXT or ActionGuards.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(ActionGuards.isPrivateInputType(ActionGuards.TYPE_CLASS_NUMBER or ActionGuards.TYPE_NUMBER_VARIATION_PASSWORD))

        val sensitive = UiNode(sensitive = true, editable = true, text = "")
        assertEquals(GuardBlock.SENSITIVE_NODE, ActionGuards.blockNode(sensitive, "com.android.chrome", false))

        assertEquals(
            GuardBlock.PERMISSION_OR_INSTALLER,
            ActionGuards.blockWindow("com.android.permissioncontroller", false),
        )
        assertEquals(
            GuardBlock.PERMISSION_OR_INSTALLER,
            ActionGuards.blockWindow("com.google.android.permissioncontroller", false),
        )
        assertEquals(
            GuardBlock.PERMISSION_OR_INSTALLER,
            ActionGuards.blockWindow("com.android.packageinstaller", false),
        )
        assertEquals(
            GuardBlock.PERMISSION_OR_INSTALLER,
            ActionGuards.blockWindow("com.google.android.packageinstaller", false),
        )
        assertEquals(
            GuardBlock.PERMISSION_OR_INSTALLER,
            ActionGuards.blockWindow("com.samsung.android.packageinstaller", false),
        )
        assertEquals(GuardBlock.KEYGUARD, ActionGuards.blockWindow("com.android.chrome", keyguardLocked = true))
        assertEquals(GuardBlock.NONE, ActionGuards.blockWindow("com.android.chrome", keyguardLocked = false))

        val sendField = UiNode(text = "Message", editable = true, hintText = "Send a message")
        assertTrue(ActionGuards.blocksEnterToSend(ActionGuards.IME_ACTION_SEND, sendField, "com.android.chrome", false))
        assertTrue(ActionGuards.blocksEnterToSend(ActionGuards.IME_ACTION_DONE, sendField, "com.android.chrome", false, "send"))
        assertTrue(ActionGuards.blocksEnterToSend(ActionGuards.IME_ACTION_SEND, password, "com.android.chrome", false))
        assertFalse(
            ActionGuards.blocksEnterToSend(
                ActionGuards.IME_ACTION_DONE,
                UiNode(text = "Search", editable = true),
                "com.android.chrome",
                false,
            ),
        )
        assertFalse(
            ActionGuards.blocksTypedSubmit(
                "I'll send the file tomorrow",
                ActionGuards.IME_ACTION_SEND,
                sendField,
                "com.android.chrome",
                false,
            ),
        )
        assertFalse(ActionGuards.typedTextSubmits("I'll send the file tomorrow"))
        assertTrue(ActionGuards.typedTextSubmits("hello\n"))
        assertTrue(ActionGuards.typedTextSubmits("hello\r"))
        assertTrue(
            ActionGuards.blocksTypedSubmit(
                "hello\n",
                ActionGuards.IME_ACTION_SEND,
                sendField,
                "com.android.chrome",
                false,
            ),
        )
        assertTrue(
            ActionGuards.blocksTypedSubmit(
                "delete this\r",
                ActionGuards.IME_ACTION_DONE,
                sendField,
                "com.android.chrome",
                false,
            ),
        )

        assertTrue(ActionGuards.readbackMatches("hello", "hello"))
        assertTrue(ActionGuards.readbackMatches("hello", "say hello"))
        assertFalse(ActionGuards.readbackMatches("hello", "world"))
        assertEquals(TypePath.SET_TEXT, TypingCommit.choose(true, true, true))
        assertEquals(TypePath.INPUT_CONNECTION, TypingCommit.choose(true, false, true))
        assertEquals(TypePath.FAILED, TypingCommit.choose(false, false, false))
        assertTrue(TypingCommit.succeeded(TypePath.SET_TEXT, true))
        assertFalse(TypingCommit.succeeded(TypePath.INPUT_CONNECTION, false))
    }

    @Test
    fun multiWindowWalkSkipsOcclusionTinyInvisibleAndCycles() {
        val screen = RectI(0, 0, 400, 800)
        val hidden = WalkNode(
            identity = 1,
            text = "Behind dialog",
            clickable = true,
            bounds = RectI(40, 200, 200, 260),
        )
        val visible = WalkNode(
            identity = 2,
            text = "Open",
            clickable = true,
            bounds = RectI(40, 40, 160, 100),
        )
        val tiny = WalkNode(
            identity = 3,
            text = "dot",
            bounds = RectI(10, 10, 13, 13),
        )
        val invisible = WalkNode(
            identity = 4,
            text = "ghost",
            visible = false,
            bounds = RectI(20, 20, 80, 80),
        )
        val offscreen = WalkNode(
            identity = 5,
            text = "away",
            bounds = RectI(900, 900, 980, 980),
        )
        val cycleChild = WalkNode(
            identity = 6,
            text = "cycle",
            bounds = RectI(10, 450, 80, 490),
        )
        val appRoot = WalkNode(
            identity = 10,
            bounds = RectI(0, 0, 400, 800),
            children = listOf(hidden, visible, tiny, invisible, offscreen, cycleChild, cycleChild),
        )
        val dialogButton = WalkNode(
            identity = 20,
            text = "Allow",
            clickable = true,
            bounds = RectI(60, 210, 180, 250),
        )
        val dialogRoot = WalkNode(
            identity = 21,
            bounds = RectI(20, 180, 380, 420),
            children = listOf(dialogButton),
        )
        val imeKey = WalkNode(
            identity = 30,
            text = "q",
            clickable = true,
            bounds = RectI(10, 620, 40, 660),
        )
        val assembled = TreeWalk.assemble(
            listOf(
                WindowLayer(1, layer = 1, WindowKind.APPLICATION, screen, opaque = true, "com.android.chrome", appRoot),
                WindowLayer(2, layer = 3, WindowKind.APPLICATION, RectI(20, 180, 380, 420), opaque = true, "com.android.chrome", dialogRoot),
                WindowLayer(3, layer = 4, WindowKind.INPUT_METHOD, RectI(0, 600, 400, 800), opaque = true, "com.google.android.inputmethod.latin", WalkNode(31, bounds = RectI(0, 600, 400, 800), children = listOf(imeKey))),
                WindowLayer(4, layer = 9, WindowKind.ACCESSIBILITY_OVERLAY, RectI(100, 0, 300, 80), opaque = false, "com.voxai.local", WalkNode(40, text = "pill", bounds = RectI(100, 0, 300, 80))),
            ),
            screen,
        )
        val labels = flatten(assembled).map { it.label }.filter { it.isNotBlank() }
        assertTrue(labels.contains("Allow"))
        assertTrue(labels.contains("Open"))
        assertTrue(labels.contains("q"))
        assertFalse(labels.contains("Behind dialog"))
        assertFalse(labels.contains("dot"))
        assertFalse(labels.contains("ghost"))
        assertFalse(labels.contains("away"))
        assertFalse(labels.contains("pill"))
        assertEquals(1, labels.count { it == "cycle" })

        val deep = deepNode(0, TreeWalk.MAX_DEPTH + 4)
        val capped = TreeWalk.assemble(
            listOf(WindowLayer(1, 1, WindowKind.APPLICATION, screen, true, "app", deep)),
            screen,
        )
        assertTrue(depthOf(capped.first()) <= TreeWalk.MAX_DEPTH + 1)

        val secret = WalkNode(
            identity = 50,
            text = "hunter2",
            password = true,
            sensitive = true,
            editable = true,
            bounds = RectI(10, 10, 200, 50),
        )
        val redacted = TreeWalk.assemble(
            listOf(WindowLayer(1, 1, WindowKind.APPLICATION, screen, true, "app", secret)),
            screen,
        ).first()
        assertEquals("", redacted.text)
        assertTrue(redacted.password)
        assertTrue(redacted.sensitive)
    }

    @Test
    fun sessionCapStopsAtTenMinutes() {
        assertEquals(10L * 60L * 1000L, SessionCap.MAX_MS)
        assertFalse(SessionCap.expired(1_000L, 1_000L + SessionCap.MAX_MS - 1))
        assertTrue(SessionCap.expired(1_000L, 1_000L + SessionCap.MAX_MS))
        assertFalse(SessionCap.expired(0L, SessionCap.MAX_MS))
        assertEquals(0L, SessionCap.remainingMs(1_000L, 1_000L + SessionCap.MAX_MS))
        assertEquals("Listening stopped after 10 minutes.", SessionCap.STATUS)
    }

    @Test
    fun verificationChallengeHandsControlBack() {
        assertEquals("Verification needed — please finish on screen", VerificationHandback.STATUS)

        val smsOtp = UiNode(
            hintText = "smsOTP",
            viewId = "com.bank:id/otp_code",
            editable = true,
            focused = true,
            bounds = RectI(10, 10, 200, 50),
        )
        assertTrue(VerificationHandback.detected(listOf(smsOtp), "com.example.app"))

        val twoFa = UiNode(contentDescription = "2FA app OTP", editable = true, bounds = RectI(10, 10, 200, 50))
        assertTrue(VerificationHandback.matchesNode(twoFa))

        val phrases = listOf(
            "one-time code",
            "verification code",
            "2-step verification",
            "security code",
            "CAPTCHA",
            "verify it's you",
        )
        for (phrase in phrases) {
            val node = UiNode(text = phrase, bounds = RectI(0, 0, 200, 40))
            assertTrue(phrase, VerificationHandback.detected(listOf(node)))
        }

        val biometric = UiNode(
            className = "android.hardware.biometrics.BiometricPrompt",
            text = "Verify it's you",
            bounds = RectI(0, 0, 300, 200),
        )
        assertTrue(VerificationHandback.detected(listOf(biometric), "com.android.systemui"))

        val ordinary = UiNode(text = "Inbox", clickable = true, bounds = RectI(0, 0, 80, 40))
        assertFalse(VerificationHandback.detected(listOf(ordinary), "com.android.chrome"))
        assertTrue(PrivacyNotice.BODY.contains("100% locally"))
        assertTrue(PrivacyNotice.BODY.contains("never sends screen content or audio"))
        assertTrue(PrivacyNotice.BODY.contains("actively listening"))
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

    private fun deepNode(depth: Int, max: Int): WalkNode {
        val child = if (depth >= max) {
            emptyList()
        } else {
            listOf(deepNode(depth + 1, max))
        }
        return WalkNode(
            identity = 1000 + depth,
            text = "d$depth",
            bounds = RectI(0, 0, 100, 100),
            children = child,
        )
    }

    private fun depthOf(node: UiNode): Int {
        if (node.children.isEmpty()) return 1
        return 1 + node.children.maxOf { depthOf(it) }
    }
}
