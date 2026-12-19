package com.voxai.local.core

import com.voxai.local.core.overlay.MicLevel
import com.voxai.local.core.overlay.OverlayExpandMachine
import com.voxai.local.core.overlay.OverlayExpandPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayExpandTest {
    @Test
    fun defaultCollapsedTapTogglesDragDoesNotDismissResets() {
        val machine = OverlayExpandMachine()
        assertEquals(OverlayExpandPhase.COLLAPSED, machine.phase)
        assertFalse(machine.expanded)

        machine.onShow()
        assertEquals(OverlayExpandPhase.COLLAPSED, machine.phase)

        assertTrue(machine.onWaveformTap(movedPastSlop = false))
        assertEquals(OverlayExpandPhase.EXPANDED, machine.phase)
        assertTrue(machine.expanded)

        assertTrue(machine.onWaveformTap(movedPastSlop = false))
        assertEquals(OverlayExpandPhase.COLLAPSED, machine.phase)

        machine.onPointerDown()
        machine.onDragPastSlop()
        assertTrue(machine.dragging)
        assertFalse(machine.onWaveformTap(movedPastSlop = true))
        assertEquals(OverlayExpandPhase.COLLAPSED, machine.phase)
        machine.onPointerUp()
        assertFalse(machine.dragging)

        machine.onWaveformTap(movedPastSlop = false)
        assertEquals(OverlayExpandPhase.EXPANDED, machine.phase)
        machine.onPointerDown()
        machine.onDragPastSlop()
        assertFalse(machine.onWaveformTap(movedPastSlop = true))
        assertEquals(OverlayExpandPhase.EXPANDED, machine.phase)

        machine.onDismiss()
        assertEquals(OverlayExpandPhase.COLLAPSED, machine.phase)
        assertFalse(machine.expanded)
        assertFalse(machine.dragging)

        machine.onShow()
        assertEquals(OverlayExpandPhase.COLLAPSED, machine.phase)

        assertEquals(0f, MicLevel.fromRms(0.0), 0.001f)
        assertTrue(MicLevel.fromRmsDb(8f) > MicLevel.fromRmsDb(0f))
        val smoothed = MicLevel.smooth(0.1f, 1f)
        assertTrue(smoothed > 0.1f && smoothed < 1f)
    }
}
