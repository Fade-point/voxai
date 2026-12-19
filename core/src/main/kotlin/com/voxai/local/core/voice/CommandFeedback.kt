package com.voxai.local.core.voice

/**
 * What the session may say out loud after a command.
 *
 * Unmatched speech is common while someone is still talking. Speaking
 * "I didn't catch a command" over them is noise. That case stays visual.
 */
object CommandFeedback {
    const val UNMATCHED = "I didn't catch a command."
    const val UNMATCHED_STATUS = "Didn't catch a command"

    /** False for unmatched chatter. True for answers the user asked to hear. */
    fun shouldSpeak(message: String): Boolean {
        val clean = message.trim()
        if (clean.isEmpty()) return false
        if (clean.equals(UNMATCHED, ignoreCase = true)) return false
        if (clean.equals(UNMATCHED_STATUS, ignoreCase = true)) return false
        return true
    }
}
