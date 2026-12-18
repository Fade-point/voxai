package com.voxai.local.core.safety

import com.voxai.local.core.text.Utterance

/**
 * Exact abort and commit phrases after [com.voxai.local.core.text.Utterance.normalize].
 *
 * Partial speech that equals one of these aborts the session before routing.
 */
object KillSwitch {
    private val abort = setOf(
        "stop",
        "cancel",
        "stop it",
        "cancel that",
        "never mind",
        "nevermind",
        "abort",
        "halt",
        "stop listening",
    )

    private val go = setOf(
        "go",
        "go ahead",
        "do it",
        "yes go",
    )

    /** True for stop, cancel, abort, halt, never mind, and the other abort phrases. */
    fun isAbort(utterance: String): Boolean = Utterance.normalize(utterance) in abort

    /** True for "go", "go ahead", "do it", and "yes go". Only meaningful while a countdown is armed. */
    fun isGo(utterance: String): Boolean = Utterance.normalize(utterance) in go
}
