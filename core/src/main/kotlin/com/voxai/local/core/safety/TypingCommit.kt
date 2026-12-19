package com.voxai.local.core.safety

/** Result of a hardened text commit. */
enum class TypePath {
    SET_TEXT,
    INPUT_CONNECTION,
    FAILED,
}

/**
 * Chooses a typing path and checks readback.
 *
 * `ACTION_SET_TEXT` is preferred. API 33+ accessibility InputConnection is
 * the fallback. Clipboard is not used.
 */
object TypingCommit {
    fun choose(setTextOk: Boolean, setTextReadback: Boolean, inputConnectionAvailable: Boolean): TypePath {
        if (setTextOk && setTextReadback) return TypePath.SET_TEXT
        if (inputConnectionAvailable) return TypePath.INPUT_CONNECTION
        return TypePath.FAILED
    }

    fun succeeded(path: TypePath, readbackOk: Boolean): Boolean {
        return path != TypePath.FAILED && readbackOk
    }
}
