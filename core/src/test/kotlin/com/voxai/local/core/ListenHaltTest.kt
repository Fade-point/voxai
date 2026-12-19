package com.voxai.local.core

import com.voxai.local.core.overlay.PillAction
import com.voxai.local.core.overlay.PillActions
import com.voxai.local.core.voice.ListenControl
import com.voxai.local.core.voice.ListenHalt
import com.voxai.local.core.voice.ListenSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenHaltTest {
    @Test
    fun userStopReleasesEveryCapturePathAndDoesNotRestart() {
        val plan = ListenHalt.userStop()
        assertTrue(plan.releasesMicrophone())
        assertTrue(plan.invalidateGeneration)
        assertTrue(plan.cancelRestartCallbacks)
        assertTrue(plan.stopAudioRecordBeforeJoin)
        assertTrue(plan.joinCaptureThread)
        assertTrue(plan.releaseAudioRecord)
        assertTrue(plan.cancelSpeechRecognizer)
        assertTrue(plan.destroySpeechRecognizer)
        assertTrue(plan.stopForegroundRemove)
        assertTrue(plan.stopSessionService)
        assertFalse(plan.restartCapture)
    }

    @Test
    fun stopClearsListenWantedSoALateServiceStartCannotCapture() {
        val control = ListenControl()
        control.start()
        assertTrue(control.mayCapture())

        val plan = control.stop()
        assertTrue(plan.releasesMicrophone())
        assertFalse(control.listenWanted)
        assertFalse(control.mayCapture())
        assertEquals(1, control.haltCount)

        control.stop()
        assertFalse(control.mayCapture())
        assertEquals(2, control.haltCount)
    }

    @Test
    fun overlayStopAndCloseBothHaltListening() {
        val stop = PillActions.command(PillAction.STOP)
        val close = PillActions.command(PillAction.CLOSE)
        assertTrue(stop.stopListening)
        assertTrue(close.stopListening)

        val session = ListenSession()
        val live = session.start()
        session.stop()
        assertFalse(session.isLive(live))
        assertFalse(session.shouldRestart(live, ListenSession.EndKind.RESULT, null))
        assertFalse(session.shouldRestart(live, ListenSession.EndKind.ERROR, ListenSession.ERROR_NO_MATCH))
    }

    @Test
    fun aNewStartAfterStopCanListenAgain() {
        val control = ListenControl()
        control.start()
        control.stop()
        control.start()
        assertTrue(control.mayCapture())
    }
}
