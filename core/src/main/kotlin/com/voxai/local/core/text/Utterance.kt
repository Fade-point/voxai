package com.voxai.local.core.text

import java.util.Locale

object Utterance {
    fun normalize(raw: String): String {
        return raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9' ]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
