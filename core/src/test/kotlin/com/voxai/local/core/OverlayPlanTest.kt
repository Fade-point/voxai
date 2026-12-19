package com.voxai.local.core

import com.voxai.local.core.overlay.OverlayDisplay
import com.voxai.local.core.overlay.OverlayFlag
import com.voxai.local.core.overlay.OverlayGate
import com.voxai.local.core.overlay.OverlayPlacement
import com.voxai.local.core.overlay.OverlayWindowKind
import com.voxai.local.core.overlay.OverlayWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPlanTest {
    private val cover = OverlayDisplay(
        widthPx = 1248,
        heightPx = 1972,
        density = 2.5f,
        statusBarPx = 80,
        cutoutTopPx = 96,
        cutoutLeftPx = 0,
        cutoutRightPx = 0,
        cutoutBottomPx = 0,
        navigationBarPx = 48,
    )

    private val inner = OverlayDisplay(
        widthPx = 2448,
        heightPx = 1848,
        density = 2.25f,
        statusBarPx = 72,
        cutoutTopPx = 40,
        cutoutLeftPx = 24,
        cutoutRightPx = 24,
        cutoutBottomPx = 0,
        navigationBarPx = 36,
    )

    @Test
    fun accessibilityWindowDoesNotNeedDrawOverlayPermission() {
        val choice = OverlayGate.choose(
            accessibilityConnected = true,
            accessibilityAttachFailed = false,
            canDrawOverlays = false,
        )
        assertEquals(OverlayWindowKind.ACCESSIBILITY, choice.window)
        assertFalse(choice.askDrawOverlay)
        assertTrue(choice.canShow)
    }

    @Test
    fun failedAccessibilityWindowFallsBackWhenDrawOverlayIsGranted() {
        val choice = OverlayGate.choose(
            accessibilityConnected = true,
            accessibilityAttachFailed = true,
            canDrawOverlays = true,
        )
        assertEquals(OverlayWindowKind.APPLICATION, choice.window)
        assertEquals("accessibility-overlay-failed", choice.detail)
    }

    @Test
    fun listeningWithoutEitherGrantAsksForBoth() {
        val choice = OverlayGate.choose(
            accessibilityConnected = false,
            accessibilityAttachFailed = false,
            canDrawOverlays = false,
        )
        assertEquals(null, choice.window)
        assertTrue(choice.askDrawOverlay)
        assertTrue(choice.askAccessibility)
        assertEquals("needs-access", choice.detail)
    }

    @Test
    fun drawOverlayAloneCanShowThePill() {
        val choice = OverlayGate.choose(
            accessibilityConnected = false,
            accessibilityAttachFailed = false,
            canDrawOverlays = true,
        )
        assertEquals(OverlayWindowKind.APPLICATION, choice.window)
        assertTrue(choice.askAccessibility)
        assertFalse(choice.askDrawOverlay)
    }

    @Test
    fun coverAndInnerPlacementsStayInsideInsets() {
        for (display in listOf(cover, inner)) {
            val missing = OverlayPlacement.center(display, measuredWidth = 0, measuredHeight = 0)
            assertTrue(OverlayPlacement.fullyVisible(display, missing))
            assertTrue(missing.widthPx >= OverlayPlacement.minimumWidth(display).coerceAtMost(display.widthPx))
            assertTrue(missing.heightPx > 0)
            assertTrue(missing.y >= maxOf(display.statusBarPx, display.cutoutTopPx))

            val centered = OverlayPlacement.center(display, 900, 160)
            assertTrue(OverlayPlacement.fullyVisible(display, centered))

            val dragged = OverlayPlacement.drag(display, centered.widthPx, centered.heightPx, x = -400, y = 9_000)
            assertTrue(OverlayPlacement.fullyVisible(display, dragged))
            assertTrue(dragged.x >= display.cutoutLeftPx)
            assertTrue(dragged.x + dragged.widthPx <= display.widthPx - display.cutoutRightPx)
        }
    }

    @Test
    fun foldRecentersInsideTheNewDisplay() {
        val onCover = OverlayPlacement.center(cover, 800, 140)
        val onInner = OverlayPlacement.center(inner, onCover.widthPx, onCover.heightPx)
        assertTrue(onInner.x != onCover.x || inner.widthPx != cover.widthPx)
        assertTrue(OverlayPlacement.fullyVisible(inner, onInner))
        assertTrue(onInner.x + onInner.widthPx <= inner.widthPx - inner.cutoutRightPx)
    }

    @Test
    fun pillAndFeedbackUseDifferentTouchFlags() {
        assertTrue(OverlayFlag.NOT_TOUCH_MODAL in OverlayWindows.pillFlags())
        assertFalse(OverlayFlag.NOT_TOUCHABLE in OverlayWindows.pillFlags())
        assertTrue(OverlayFlag.NOT_TOUCHABLE in OverlayWindows.feedbackFlags())
        assertTrue(OverlayFlag.NOT_FOCUSABLE in OverlayWindows.pillFlags())
        assertTrue(OverlayFlag.LAYOUT_IN_SCREEN in OverlayWindows.feedbackFlags())
        assertTrue(OverlayFlag.TRANSLUCENT in OverlayWindows.pillFlags())
        assertTrue(com.voxai.local.core.overlay.OverlayTouch.pillReceivesTaps())
        assertTrue(com.voxai.local.core.overlay.OverlayTouch.feedbackPassesTouchesThrough())
        assertFalse(com.voxai.local.core.overlay.OverlayTouch.pillShowsListening(listening = true, stopped = true))
        assertTrue(com.voxai.local.core.overlay.OverlayTouch.pillShowsListening(listening = true, stopped = false))
    }
}
