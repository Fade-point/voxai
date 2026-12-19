package com.voxai.local.core.safety

/**
 * Copy shown before Android's Accessibility Settings.
 *
 * The notice is local-only: VoxAI does not send screen content or audio off
 * the phone, and it only reads or acts while a listening session is active.
 */
object PrivacyNotice {
    const val TITLE = "Before you turn on accessibility"
    const val BODY =
        "VoxAI runs 100% locally on this phone. It never sends screen content or audio off the device. " +
            "It only reads the screen and performs actions while you are actively listening."
    const val CONTINUE = "Open accessibility settings"
    const val CANCEL = "Not now"
}
