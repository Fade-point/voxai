package com.voxai.local.core.tutorial

import com.voxai.local.core.safety.PrivacyNotice

/** Color role for a tutorial step badge. Maps onto the indigo / teal / amber palette. */
enum class TutorialTone {
    INDIGO,
    TEAL,
    AMBER,
    ROSE,
}

/** Stable ids for the four setup and tutorial pages. */
enum class TutorialStepId {
    WELCOME,
    PERMISSIONS,
    MODEL,
    HOW_TO_USE,
}

/** One short how-to line on the last tutorial page. */
data class TutorialBullet(
    val title: String,
    val body: String,
)

/** One page of the first-run setup and the re-openable tutorial. */
data class TutorialStep(
    val id: TutorialStepId,
    val title: String,
    val body: String,
    val tone: TutorialTone,
    val bullets: List<TutorialBullet> = emptyList(),
    val hint: String = "",
)

/**
 * Copy for the refreshed first-run setup and the anytime tutorial.
 *
 * Four concise pages cover local privacy, permissions, the recommended model,
 * and the v1.3.0 overlay and safety behavior.
 */
object TutorialGuide {
    const val VIEW_TUTORIAL = "View tutorial"
    const val SETTINGS_TUTORIAL_TITLE = "Tutorial"
    const val SETTINGS_TUTORIAL_BODY =
        "Open the setup and how-to anytime. This does not reset onboarding."
    const val RESTRICTED_HINT =
        "If Android hides the accessibility switch, open App info, tap the menu, and turn on Allow restricted settings."
    const val SEARCH_IMPORT_NOTE =
        "Search Hugging Face and Import Your Own stay available anytime in Local Models."
    const val FIRST_RUN_FINISH = "Start using VoxAI"
    const val REPLAY_FINISH = "Close tutorial"
    const val CLOSE_REPLAY = "Close"

    val steps: List<TutorialStep> = listOf(
        TutorialStep(
            id = TutorialStepId.WELCOME,
            title = "Welcome & 100% Local Privacy",
            body = "Voice, screen understanding, and AI run 100% on this phone. " +
                "Network access is used only when you download models from Hugging Face.",
            tone = TutorialTone.INDIGO,
        ),
        TutorialStep(
            id = TutorialStepId.PERMISSIONS,
            title = "Permissions Setup",
            body = "Allow Microphone, Accessibility, and Overlay so VoxAI can hear you, " +
                "read the screen while you listen, and show the waveform. " +
                PrivacyNotice.BODY,
            tone = TutorialTone.TEAL,
            hint = RESTRICTED_HINT,
        ),
        TutorialStep(
            id = TutorialStepId.MODEL,
            title = "Install Recommended Local Model",
            body = "One tap installs Sico-GUI-4B and Fluid Speech Pro. The download runs in the " +
                "background and resumes after a call, lock screen, or fold. " +
                SEARCH_IMPORT_NOTE,
            tone = TutorialTone.AMBER,
        ),
        TutorialStep(
            id = TutorialStepId.HOW_TO_USE,
            title = "How to Use VoxAI",
            body = "A short tour of Start, the waveform overlay, the menu, and built-in safety.",
            tone = TutorialTone.ROSE,
            bullets = listOf(
                TutorialBullet(
                    "Start / Stop",
                    "Tap the single Start / Stop button on Home to launch or end a session.",
                ),
                TutorialBullet(
                    "Compact waveform",
                    "VoxAI opens as a compact, semi-transparent waveform that reacts to your voice. Drag it anywhere on screen.",
                ),
                TutorialBullet(
                    "Expand and collapse",
                    "Tap the waveform to expand the solid full overlay with Start / Stop, status and transcript, and X to stop and close. Tap the waveform again to collapse.",
                ),
                TutorialBullet(
                    "Hamburger menu",
                    "Use the top-right hamburger menu to switch between Home, Local Models, Settings & Appearance (Bright / Dark / System), and Permissions / Diagnostics.",
                ),
                TutorialBullet(
                    "Built-in safety",
                    "Touch the screen anytime to take back control. Password, sensitive, and OTP / verification screens hand back automatically. Irreversible actions such as send, delete, and payment wait for a visible 5-second confirmation countdown.",
                ),
            ),
        ),
    )

    fun step(index: Int): TutorialStep = steps[index.coerceIn(0, steps.lastIndex)]

    fun indexOf(id: TutorialStepId): Int = steps.indexOfFirst { it.id == id }
}
