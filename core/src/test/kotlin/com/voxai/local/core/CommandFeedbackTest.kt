package com.voxai.local.core

import com.voxai.local.core.overlay.OverlayDisplaySync
import com.voxai.local.core.overlay.OverlaySyncAction
import com.voxai.local.core.voice.CommandFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandFeedbackTest {
    @Test
    fun unmatchedCommandStaysSilent() {
        assertFalse(CommandFeedback.shouldSpeak(CommandFeedback.UNMATCHED))
        assertFalse(CommandFeedback.shouldSpeak(CommandFeedback.UNMATCHED_STATUS))
        assertFalse(CommandFeedback.shouldSpeak("  "))
        assertTrue(CommandFeedback.shouldSpeak("Opening Clock."))
        assertTrue(CommandFeedback.shouldSpeak("Going home."))
    }

    @Test
    fun identicalDisplaySnapshotsDoNotRebindOrFlash() {
        val cover = com.voxai.local.core.overlay.OverlayDisplay(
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
        assertEquals(OverlaySyncAction.IGNORE, OverlayDisplaySync.decide(cover, cover, 0, 0))
    }
}
