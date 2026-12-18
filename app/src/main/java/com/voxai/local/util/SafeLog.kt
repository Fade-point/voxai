package com.voxai.local.util

import android.util.Log

/**
 * Logcat gate.
 *
 * Only short status codes are written. Transcripts, prompts, screenshots, and
 * typed text must not be passed here. Events that fail the pattern are dropped.
 */
object SafeLog {
    private val code = Regex("[A-Za-z0-9_.:-]{1,64}")

    /** Write [event] at info level when it is 1..64 characters of a safe code alphabet. */
    fun code(event: String) {
        if (!code.matches(event)) return
        Log.i("VoxAI", event)
    }
}
