package com.voxai.local.core.overlay

/**
 * Pill Start / Stop chrome for one listening snapshot.
 *
 * Idle shows Start with the primary fill. Listening shows Stop with the red
 * fill. The same model drives the overlay view and the unit tests.
 */
data class PillListenChrome(
    val label: String,
    val contentDescription: String,
    val listening: Boolean,
    val style: PillListenStyle,
    val action: PillAction,
)

enum class PillListenStyle {
    PRIMARY,
    STOP,
}

/** Maps live listening state onto the pill's Start / Stop button. */
object PillListenButton {
    const val START_LABEL = "Start"
    const val STOP_LABEL = "Stop"
    const val START_DESCRIPTION = "Start VoxAI"
    const val STOP_DESCRIPTION = "Stop VoxAI"

    fun chrome(listening: Boolean): PillListenChrome {
        return if (listening) {
            PillListenChrome(
                label = STOP_LABEL,
                contentDescription = STOP_DESCRIPTION,
                listening = true,
                style = PillListenStyle.STOP,
                action = PillAction.STOP,
            )
        } else {
            PillListenChrome(
                label = START_LABEL,
                contentDescription = START_DESCRIPTION,
                listening = false,
                style = PillListenStyle.PRIMARY,
                action = PillAction.START,
            )
        }
    }
}
