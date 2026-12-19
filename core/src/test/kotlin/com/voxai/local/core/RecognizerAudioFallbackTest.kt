package com.voxai.local.core

import com.voxai.local.core.voice.RecognizerAudioFallback
import com.voxai.local.core.voice.RecognizerAudioFallbackSession
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognizerAudioFallbackTest {
    @Test
    fun rejectingInjectedAudioBeforeReadyFallsBackToEarconGuard() {
        val session = RecognizerAudioFallbackSession()
        assertTrue(session.start(apiSupported = true))
        assertTrue(session.injectedAudio)
        assertFalse(session.earconGuardArmed)

        val wasInjected = session.injectedAudio
        assertTrue(session.onError(wasInjected, RecognizerAudioFallback.ERROR_CLIENT))
        assertTrue(session.audioSourceRejected)

        assertFalse(session.start(apiSupported = true))
        assertFalse(session.injectedAudio)
        assertTrue(session.earconGuardArmed)
    }

    @Test
    fun audioErrorBeforeReadyAlsoFallsBackAndReadyBlocksTheRetry() {
        val session = RecognizerAudioFallbackSession()
        session.start(apiSupported = true)
        val wasInjected = session.injectedAudio
        assertTrue(session.onError(wasInjected, RecognizerAudioFallback.ERROR_AUDIO))
        assertTrue(session.audioSourceRejected)
        assertFalse(session.start(apiSupported = true))
        assertTrue(session.earconGuardArmed)

        assertTrue(
            RecognizerAudioFallback.shouldFallbackToEarconGuard(
                wasInjected = true,
                heardReady = false,
                error = RecognizerAudioFallback.ERROR_AUDIO,
            ),
        )
        assertTrue(
            RecognizerAudioFallback.shouldFallbackToEarconGuard(
                wasInjected = true,
                heardReady = false,
                error = RecognizerAudioFallback.ERROR_CLIENT,
            ),
        )
        assertFalse(
            RecognizerAudioFallback.shouldFallbackToEarconGuard(
                wasInjected = true,
                heardReady = true,
                error = RecognizerAudioFallback.ERROR_CLIENT,
            ),
        )
        assertFalse(
            RecognizerAudioFallback.shouldFallbackToEarconGuard(
                wasInjected = false,
                heardReady = false,
                error = RecognizerAudioFallback.ERROR_AUDIO,
            ),
        )
        assertFalse(RecognizerAudioFallback.useInjectedAudio(apiSupported = true, previouslyRejected = true))
        assertTrue(RecognizerAudioFallback.useEarconGuard(injectedThisStart = false))
        assertFalse(RecognizerAudioFallback.useEarconGuard(injectedThisStart = true))
    }
}
