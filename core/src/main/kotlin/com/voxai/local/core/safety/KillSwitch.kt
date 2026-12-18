package com.voxai.local.core.safety

import com.voxai.local.core.text.Utterance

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

    fun isAbort(utterance: String): Boolean = Utterance.normalize(utterance) in abort

    fun isGo(utterance: String): Boolean = Utterance.normalize(utterance) in go
}
