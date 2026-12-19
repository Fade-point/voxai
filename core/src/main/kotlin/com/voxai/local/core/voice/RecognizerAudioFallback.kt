package com.voxai.local.core.voice

/**
 * When the injected `EXTRA_AUDIO_SOURCE` pipe is rejected, retry with
 * [EarconGuard]-style stream dipping instead of leaving the start path stuck.
 *
 * Error codes match `SpeechRecognizer.ERROR_AUDIO` (3) and `ERROR_CLIENT` (5).
 * Capture `wasInjected` before any restore that clears the injected flag.
 */
object RecognizerAudioFallback {
    const val ERROR_AUDIO = 3
    const val ERROR_CLIENT = 5

    fun shouldFallbackToEarconGuard(wasInjected: Boolean, heardReady: Boolean, error: Int): Boolean {
        return wasInjected && !heardReady && (error == ERROR_CLIENT || error == ERROR_AUDIO)
    }

    fun useInjectedAudio(apiSupported: Boolean, previouslyRejected: Boolean): Boolean {
        return apiSupported && !previouslyRejected
    }

    fun useEarconGuard(injectedThisStart: Boolean): Boolean = !injectedThisStart
}

/**
 * One recognizer start, including a clean retry after the pipe is rejected.
 */
class RecognizerAudioFallbackSession {
    var audioSourceRejected: Boolean = false
        private set

    var injectedAudio: Boolean = false
        private set

    var heardReady: Boolean = false
        private set

    var earconGuardArmed: Boolean = false
        private set

    fun start(apiSupported: Boolean): Boolean {
        heardReady = false
        injectedAudio = RecognizerAudioFallback.useInjectedAudio(apiSupported, audioSourceRejected)
        earconGuardArmed = RecognizerAudioFallback.useEarconGuard(injectedAudio)
        return injectedAudio
    }

    fun onReadyForSpeech() {
        heardReady = true
    }

    /**
     * Restore happens first and clears [injectedAudio]. The caller must pass
     * the flag captured before that restore.
     */
    fun onError(wasInjected: Boolean, error: Int): Boolean {
        injectedAudio = false
        earconGuardArmed = false
        if (!RecognizerAudioFallback.shouldFallbackToEarconGuard(wasInjected, heardReady, error)) {
            return false
        }
        audioSourceRejected = true
        return true
    }
}
