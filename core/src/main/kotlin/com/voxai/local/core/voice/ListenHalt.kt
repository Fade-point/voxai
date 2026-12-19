package com.voxai.local.core.voice

/**
 * Ordered teardown for one user Stop or Close.
 *
 * AudioRecord must be stopped before the capture thread is joined, otherwise
 * a blocking `read` keeps the microphone open. The Android recognizer must be
 * destroyed, not only cancelled. The microphone foreground service must leave
 * the foreground and stop. Nothing in this plan schedules another capture.
 */
data class ListenHaltPlan(
    val invalidateGeneration: Boolean,
    val cancelRestartCallbacks: Boolean,
    val stopAudioRecordBeforeJoin: Boolean,
    val joinCaptureThread: Boolean,
    val releaseAudioRecord: Boolean,
    val cancelSpeechRecognizer: Boolean,
    val destroySpeechRecognizer: Boolean,
    val stopForegroundRemove: Boolean,
    val stopSessionService: Boolean,
    val restartCapture: Boolean,
) {
    /** True when every capture path is released and nothing starts again. */
    fun releasesMicrophone(): Boolean {
        return invalidateGeneration &&
            cancelRestartCallbacks &&
            stopAudioRecordBeforeJoin &&
            joinCaptureThread &&
            releaseAudioRecord &&
            cancelSpeechRecognizer &&
            destroySpeechRecognizer &&
            stopForegroundRemove &&
            stopSessionService &&
            !restartCapture
    }
}

/** Builds the halt plan used by Stop, Close, the tile, the notification, and abort phrases. */
object ListenHalt {
    fun userStop(): ListenHaltPlan = ListenHaltPlan(
        invalidateGeneration = true,
        cancelRestartCallbacks = true,
        stopAudioRecordBeforeJoin = true,
        joinCaptureThread = true,
        releaseAudioRecord = true,
        cancelSpeechRecognizer = true,
        destroySpeechRecognizer = true,
        stopForegroundRemove = true,
        stopSessionService = true,
        restartCapture = false,
    )
}

/**
 * Session flags the runtime consults after Stop.
 *
 * [listenWanted] is the only bit that may open the microphone. Stop clears it
 * before capture is torn down so a late `onStartCommand` cannot start again.
 */
class ListenControl {
    var listenWanted: Boolean = false
        private set

    var haltCount: Int = 0
        private set

    fun start() {
        listenWanted = true
    }

    /** Clear the listen request and record that a halt ran. Safe to call twice. */
    fun stop(): ListenHaltPlan {
        listenWanted = false
        haltCount += 1
        return ListenHalt.userStop()
    }

    /** A sticky or delayed service start may capture only while this is true. */
    fun mayCapture(): Boolean = listenWanted
}
