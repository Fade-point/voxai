package com.voxai.local.core

import com.voxai.local.core.voice.CommandFeedback
import com.voxai.local.core.voice.QuietListen
import com.voxai.local.core.voice.StreamVolume
import com.voxai.local.core.voice.VolumeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuietListenTest {
    @Test
    fun unmatchedCommandStaysSilentAndEarconStreamsRestore() {
        assertTrue(QuietListen.unmatchedSpeechIsSilent())
        assertFalse(CommandFeedback.shouldSpeak(CommandFeedback.UNMATCHED))
        assertTrue(QuietListen.mustRestoreAfterEarcon())
        assertTrue(QuietListen.maySilence("music"))
        assertTrue(QuietListen.maySilence("notification"))
        assertFalse(QuietListen.maySilence("alarm"))
        assertFalse(QuietListen.maySilence("ring"))
        assertFalse(QuietListen.maySilence("voice_call"))
        assertTrue(QuietListen.COMPLETE_SILENCE_MS >= 2_000)
        assertTrue(QuietListen.RESTART_DELAY_MS >= 400)
        assertTrue(QuietListen.EARCON_READY_HOLD_MS >= 200)
        assertTrue(QuietListen.EARCON_END_HOLD_MS >= 250)
        assertTrue(QuietListen.EARCON_RESTORE_MS >= 2_000)
    }

    @Test
    fun volumeSnapshotRestoresTheExactPreviousLevels() {
        val snapshot = VolumeSnapshot()
        val before = listOf(
            StreamVolume("music", 7, muted = false),
            StreamVolume("system", 4, muted = true),
            StreamVolume("notification", 5, muted = false),
        )
        snapshot.capture(before)
        snapshot.capture(listOf(StreamVolume("music", 0, muted = true)))
        assertTrue(snapshot.holding)

        val restored = snapshot.restore()
        assertEquals(before, restored)
        assertFalse(snapshot.holding)
        assertTrue(snapshot.restore().isEmpty())
    }
}
