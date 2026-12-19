package com.voxai.local.core

import com.voxai.local.core.overlay.OverlayTouch
import com.voxai.local.core.overlay.PillAction
import com.voxai.local.core.overlay.PillActions
import com.voxai.local.core.overlay.PillListenButton
import com.voxai.local.core.overlay.PillListenStyle
import com.voxai.local.core.theme.Contrast
import com.voxai.local.core.theme.VoxPalettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillListenButtonTest {
    @Test
    fun idleShowsStartWithPrimaryStyleAndStartAction() {
        val idle = PillListenButton.chrome(listening = false)
        assertEquals("Start", idle.label)
        assertEquals("Start VoxAI", idle.contentDescription)
        assertEquals(PillListenStyle.PRIMARY, idle.style)
        assertEquals(PillAction.START, idle.action)
        assertFalse(idle.listening)

        val command = PillActions.command(idle.action)
        assertTrue(command.startListening)
        assertFalse(command.stopListening)
        assertFalse(command.dismissOverlay)
    }

    @Test
    fun listeningShowsStopWithRedStyleAndStopAction() {
        val live = PillListenButton.chrome(listening = true)
        assertEquals("Stop", live.label)
        assertEquals("Stop VoxAI", live.contentDescription)
        assertEquals(PillListenStyle.STOP, live.style)
        assertEquals(PillAction.STOP, live.action)
        assertTrue(live.listening)

        val command = PillActions.command(live.action)
        assertFalse(command.startListening)
        assertTrue(command.stopListening)
        assertFalse(command.dismissOverlay)
    }

    @Test
    fun startAndStopToggleCleanlyWithListeningState() {
        var listening = false
        repeat(3) {
            val idle = PillListenButton.chrome(listening)
            assertEquals(PillListenButton.START_LABEL, idle.label)
            assertEquals(PillListenStyle.PRIMARY, idle.style)
            listening = PillActions.command(idle.action).startListening
            assertTrue(listening)

            val live = PillListenButton.chrome(listening)
            assertEquals(PillListenButton.STOP_LABEL, live.label)
            assertEquals(PillListenStyle.STOP, live.style)
            listening = !PillActions.command(live.action).stopListening
            assertFalse(listening)
        }
    }

    @Test
    fun startAndStopFillsMeetContrastInBrightAndDark() {
        assertTrue(Contrast.ratio(VoxPalettes.light.onPrimary, VoxPalettes.light.primary) >= Contrast.BODY)
        assertTrue(Contrast.ratio(VoxPalettes.dark.onPrimary, VoxPalettes.dark.primary) >= Contrast.BODY)
        assertTrue(Contrast.ratio(VoxPalettes.light.onStop, VoxPalettes.light.stop) >= Contrast.BODY)
        assertTrue(Contrast.ratio(VoxPalettes.dark.onStop, VoxPalettes.dark.stop) >= Contrast.BODY)
    }

    @Test
    fun buttonClickRequiresLiftInsideWithoutCancel() {
        assertTrue(OverlayTouch.buttonClickOnUp(liftedInside = true, cancelled = false))
        assertFalse(OverlayTouch.buttonClickOnUp(liftedInside = false, cancelled = false))
        assertFalse(OverlayTouch.buttonClickOnUp(liftedInside = true, cancelled = true))
        assertTrue(OverlayTouch.buttonPressed(inside = true, cancelled = false))
        assertFalse(OverlayTouch.buttonPressed(inside = false, cancelled = false))
    }
}
