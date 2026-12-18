package com.voxai.local.core

import com.voxai.local.core.voice.ListenSession
import com.voxai.local.core.voice.ListenSession.EndKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenSessionTest {
    @Test
    fun stopStaysStoppedAndDoesNotRestart() {
        val session = ListenSession()
        assertEquals(ListenSession.Phase.IDLE, session.phase)

        val live = session.start()
        assertEquals(ListenSession.Phase.LISTENING, session.phase)
        assertTrue(session.isLive(live))

        val stopped = session.stop()
        assertEquals(ListenSession.Phase.STOPPED, session.phase)
        assertNotEquals(live, stopped)
        assertFalse(session.isLive(live))
        assertFalse(session.isLive(stopped))

        session.stop()
        assertEquals(ListenSession.Phase.STOPPED, session.phase)
        assertFalse(session.isLive(session.generation))
    }

    @Test
    fun lateRecognizerCallbacksAfterStopDoNotRestart() {
        val session = ListenSession()
        val live = session.start()
        session.stop()

        assertFalse(session.shouldRestart(live, EndKind.ERROR, ListenSession.ERROR_CLIENT))
        assertFalse(session.shouldRestart(live, EndKind.ERROR, ListenSession.ERROR_NO_MATCH))
        assertFalse(session.shouldRestart(live, EndKind.RESULT, null))
        assertFalse(session.shouldRestart(live, EndKind.END_OF_SPEECH, null))
        assertFalse(session.shouldRestart(session.generation, EndKind.ERROR, ListenSession.ERROR_CLIENT))
        assertFalse(session.shouldRestart(session.generation, EndKind.RESULT, null))
        assertEquals(ListenSession.Phase.STOPPED, session.phase)
    }

    @Test
    fun activeSessionRestartsAfterResultButNotAfterCancelOrEndOfSpeech() {
        val session = ListenSession()
        val live = session.start()

        assertTrue(session.shouldRestart(live, EndKind.RESULT, null))
        assertTrue(session.shouldRestart(live, EndKind.ERROR, ListenSession.ERROR_NO_MATCH))
        assertFalse(session.shouldRestart(live, EndKind.ERROR, ListenSession.ERROR_CLIENT))
        assertFalse(session.shouldRestart(live, EndKind.ERROR, ListenSession.ERROR_INSUFFICIENT_PERMISSIONS))
        assertFalse(session.shouldRestart(live, EndKind.END_OF_SPEECH, null))
        assertEquals(ListenSession.Phase.LISTENING, session.phase)
    }

    @Test
    fun newSessionDoesNotHonorTheStoppedGeneration() {
        val session = ListenSession()
        val first = session.start()
        session.stop()
        val second = session.start()

        assertEquals(ListenSession.Phase.LISTENING, session.phase)
        assertTrue(session.isLive(second))
        assertFalse(session.isLive(first))
        assertFalse(session.shouldRestart(first, EndKind.ERROR, ListenSession.ERROR_CLIENT))
        assertFalse(session.shouldRestart(first, EndKind.RESULT, null))
        assertTrue(session.shouldRestart(second, EndKind.RESULT, null))
    }
}
