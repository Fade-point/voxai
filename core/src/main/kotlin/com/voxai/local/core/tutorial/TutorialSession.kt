package com.voxai.local.core.tutorial

/** First-run setup, or a later replay that must not clear the onboarding flag. */
enum class TutorialMode {
    FIRST_RUN,
    REPLAY,
}

/**
 * Tutorial visibility and step index.
 *
 * First run stays open until [finish]. Replay can be opened from the menu or
 * Settings at any time, and closing it leaves [onboardingDone] unchanged.
 */
class TutorialSession(
    onboardingDone: Boolean = false,
) {
    var onboardingDone: Boolean = onboardingDone
        private set

    var visible: Boolean = !onboardingDone
        private set

    var mode: TutorialMode = if (onboardingDone) TutorialMode.REPLAY else TutorialMode.FIRST_RUN
        private set

    var step: Int = 0
        private set

    val replay: Boolean get() = mode == TutorialMode.REPLAY && visible

    val lastIndex: Int get() = TutorialGuide.steps.lastIndex

    /** Open the tutorial from the hamburger or Settings. Does not reset onboarding. */
    fun openReplay() {
        visible = true
        mode = TutorialMode.REPLAY
        step = 0
    }

    /** Dismiss a replay. First-run setup stays open until [finish]. */
    fun closeReplay() {
        if (mode != TutorialMode.REPLAY) return
        visible = false
        step = 0
    }

    /** Finish first-run setup, or close a replay. Replay never clears [onboardingDone]. */
    fun finish() {
        if (mode == TutorialMode.FIRST_RUN) {
            onboardingDone = true
        }
        visible = false
        mode = TutorialMode.REPLAY
        step = 0
    }

    fun next() {
        if (step < lastIndex) step += 1
    }

    fun back() {
        if (step > 0) step -= 1
    }

    fun goTo(index: Int) {
        step = index.coerceIn(0, lastIndex)
    }
}
