package com.voxai.local.core

import com.voxai.local.core.overlay.OverlayDisplay
import com.voxai.local.core.overlay.OverlayDisplaySync
import com.voxai.local.core.overlay.OverlayPresence
import com.voxai.local.core.overlay.OverlaySyncAction
import com.voxai.local.core.overlay.PillAction
import com.voxai.local.core.overlay.PillActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPresenceTest {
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
    fun closeDismissesAndBlocksAutomaticReattach() {
        val presence = OverlayPresence()
        presence.requestShow()
        presence.markAttached()
        assertTrue(presence.attached)
        assertTrue(presence.mayAttach())

        val close = PillActions.command(PillAction.CLOSE)
        assertFalse(close.startListening)
        assertTrue(close.stopListening)
        assertTrue(close.dismissOverlay)
        presence.requestHide()
        presence.markDetached()

        assertTrue(presence.dismissed)
        assertFalse(presence.attached)
        assertFalse(presence.mayAttach())

        presence.markAttached()
        assertFalse(presence.attached)
        assertFalse(presence.mayAttach())
    }

    @Test
    fun stopLeavesTheOverlayEligibleToStayVisible() {
        val stop = PillActions.command(PillAction.STOP)
        assertFalse(stop.startListening)
        assertTrue(stop.stopListening)
        assertFalse(stop.dismissOverlay)

        val start = PillActions.command(PillAction.START)
        assertTrue(start.startListening)
        assertFalse(start.stopListening)
        assertFalse(start.dismissOverlay)

        val presence = OverlayPresence()
        presence.markAttached()
        assertTrue(presence.mayAttach())
        assertTrue(presence.attached)
        assertFalse(presence.dismissed)
    }

    @Test
    fun showStartListeningAndTileClearTheDismissedMark() {
        val presence = OverlayPresence()
        presence.requestHide()
        assertFalse(presence.mayAttach())

        presence.requestShow()
        assertTrue(presence.mayAttach())
        assertFalse(presence.dismissed)
        presence.markAttached()
        assertTrue(presence.attached)
    }

    @Test
    fun hideToggleDismissesWithoutPretendingTheWindowIsStillUp() {
        val presence = OverlayPresence()
        presence.markAttached()
        presence.requestHide()
        assertTrue(presence.dismissed)
        assertFalse(presence.attached)
        assertFalse(presence.mayAttach())
    }

    @Test
    fun noisyDisplayCallbacksDoNotRebindThePill() {
        assertEquals(
            OverlaySyncAction.IGNORE,
            OverlayDisplaySync.decide(cover, cover, previousDisplayId = 0, nextDisplayId = 0),
        )
        val brighter = cover.copy()
        assertEquals(
            OverlaySyncAction.IGNORE,
            OverlayDisplaySync.decide(cover, brighter, 0, 0),
        )
    }

    @Test
    fun insetChangeRepositionsAndFoldRebinds() {
        val tallerStatus = cover.copy(statusBarPx = 96)
        assertEquals(
            OverlaySyncAction.REPOSITION,
            OverlayDisplaySync.decide(cover, tallerStatus, 0, 0),
        )
        assertEquals(
            OverlaySyncAction.REBIND,
            OverlayDisplaySync.decide(cover, inner, 0, 0),
        )
        assertEquals(
            OverlaySyncAction.REBIND,
            OverlayDisplaySync.decide(cover, cover, previousDisplayId = 0, nextDisplayId = 1),
        )
        assertEquals(
            OverlaySyncAction.REPOSITION,
            OverlayDisplaySync.decide(null, cover, 0, 0),
        )
    }

    @Test
    fun unchangedLayoutDoesNotNeedAnUpdate() {
        assertFalse(OverlayDisplaySync.layoutChanged(10, 20, 300, 80, 10, 20, 300, 80))
        assertTrue(OverlayDisplaySync.layoutChanged(10, 20, 300, 80, 12, 20, 300, 80))
        assertTrue(OverlayDisplaySync.layoutChanged(10, 20, 300, 80, 10, 20, 320, 80))
    }
}
