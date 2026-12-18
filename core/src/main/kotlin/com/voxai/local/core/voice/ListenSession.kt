package com.voxai.local.core.voice

/**
 * Whether a listening session may open the microphone again.
 *
 * Stop moves the session to [Phase.STOPPED] and bumps [generation]. Callbacks that
 * still carry the generation from before Stop are stale. A client cancel
 * ([ERROR_CLIENT], the code Android's `SpeechRecognizer.cancel` reports) and a
 * missing permission never schedule another capture, even during an active session.
 */
class ListenSession {
    enum class Phase {
        IDLE,
        LISTENING,
        STOPPED,
    }

    enum class EndKind {
        RESULT,
        ERROR,
        END_OF_SPEECH,
    }

    var phase: Phase = Phase.IDLE
        private set

    var generation: Long = 0
        private set

    /** Begin a session. Returns the generation later callbacks must present. */
    fun start(): Long {
        generation += 1
        phase = Phase.LISTENING
        return generation
    }

    /**
     * End the session permanently until the next [start].
     * A second call stays [Phase.STOPPED] and still invalidates older generations.
     */
    fun stop(): Long {
        generation += 1
        phase = Phase.STOPPED
        return generation
    }

    /** True only for the generation that [start] just handed out, while still listening. */
    fun isLive(token: Long): Boolean = phase == Phase.LISTENING && token == generation

    /**
     * Whether capture should be opened again after this recognizer callback.
     * Stale tokens, a stopped session, end-of-speech, client cancellation, and a
     * missing permission all return false.
     */
    fun shouldRestart(token: Long, kind: EndKind, errorCode: Int?): Boolean {
        if (!isLive(token)) return false
        return when (kind) {
            EndKind.END_OF_SPEECH -> false
            EndKind.RESULT -> true
            EndKind.ERROR -> errorCode != ERROR_CLIENT && errorCode != ERROR_INSUFFICIENT_PERMISSIONS
        }
    }

    companion object {
        const val ERROR_CLIENT = 5
        const val ERROR_NO_MATCH = 7
        const val ERROR_INSUFFICIENT_PERMISSIONS = 9
    }
}
