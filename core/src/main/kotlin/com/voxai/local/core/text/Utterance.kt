package com.voxai.local.core.text

import java.util.Locale

/**
 * Shared text normalizer for routing and safety.
 *
 * US locale, lowercased, punctuation other than apostrophe removed, whitespace collapsed.
 */
object Utterance {
    /** Form used for phrase equality. Do not use it on text that must be typed back. */
    fun normalize(raw: String): String {
        return raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9' ]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
