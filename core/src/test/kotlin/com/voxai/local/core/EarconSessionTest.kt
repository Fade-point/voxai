package com.voxai.local.core

import com.voxai.local.core.voice.EarconPhase
import com.voxai.local.core.voice.EarconSession
import com.voxai.local.core.voice.EarconTiming
import com.voxai.local.core.voice.QuietListen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarconSessionTest {
    @Test
    fun startListeningHoldsDipUntilReadyPlusDelay() {
        val session = EarconSession()
        val watchdog = session.onStartListening()
        assertTrue(session.holding)
        assertEquals(EarconPhase.HOLDING_START, session.phase)
        assertEquals(EarconTiming.WATCHDOG_MS, watchdog)
        assertTrue(watchdog > EarconTiming.READY_HOLD_MS)

        val ready = session.onReadyForSpeech()
        assertNotNull(ready)
        assertFalse(ready!!.immediate)
        assertEquals(EarconTiming.READY_HOLD_MS, ready.delayMs)
        assertTrue(session.holding)

        session.onRestored()
        assertFalse(session.holding)
        assertEquals(EarconPhase.IDLE, session.phase)
    }

    @Test
    fun errorAndStopRestoreImmediately() {
        val session = EarconSession()
        session.onStartListening()
        val error = session.onErrorOrStop()
        assertTrue(error.immediate)
        assertEquals(0L, error.delayMs)
        assertFalse(session.holding)

        session.onStartListening()
        session.onReadyForSpeech()
        val stop = session.onErrorOrStop()
        assertTrue(stop.immediate)
        assertFalse(session.holding)
        assertEquals(EarconPhase.IDLE, session.phase)
    }

    @Test
    fun watchdogRestoresWhenReadyNeverArrives() {
        val session = EarconSession()
        session.onStartListening()
        val watchdog = session.onWatchdog()
        assertNotNull(watchdog)
        assertTrue(watchdog!!.immediate)
        assertFalse(session.holding)

        assertNull(session.onWatchdog())
        assertNull(session.onReadyForSpeech())
    }

    @Test
    fun endCueDipsThenRestoresAfterHold() {
        val session = EarconSession()
        session.onStartListening()
        session.onReadyForSpeech()
        session.onRestored()

        val end = session.onEndCue()
        assertTrue(session.holding)
        assertEquals(EarconPhase.HOLDING_END, session.phase)
        assertEquals(EarconTiming.END_HOLD_MS, end.delayMs)
        assertFalse(end.immediate)

        session.onRestored()
        assertFalse(session.holding)
        assertEquals(QuietListen.EARCON_END_HOLD_MS, EarconTiming.END_HOLD_MS)
        assertEquals(QuietListen.EARCON_READY_HOLD_MS, EarconTiming.READY_HOLD_MS)
    }
}
