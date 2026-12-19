package com.voxai.local.core.fold

import com.voxai.local.core.tutorial.TutorialGuide

/** Main destinations shown in the top-right hamburger. */
enum class AppSection {
    HOME,
    MODELS,
    SETTINGS,
    DIAGNOSTICS,
}

/**
 * Top app bar copy for one section.
 *
 * [subtitle] stays null so the bar never shows a posture or column-count line.
 * Fold layout still uses [FoldDecision]; this type only describes the chrome.
 */
data class TopBarState(
    val title: String,
    val subtitle: String?,
    val menuItems: List<String>,
)

/** Clean top-bar titles and menu labels. Posture stays in [FoldLayout], not in the bar. */
object TopBarChrome {
    val destinations: List<String> = AppSection.entries.map { title(it) }

    val menuItems: List<String> = destinations + TutorialGuide.VIEW_TUTORIAL

    val debugPostureMarkers: List<String> = listOf(
        "Cover · single column",
        "Unfolded · two panes",
        "Book · two panes",
        "Tabletop · split",
        "single column",
        "two panes",
        "two-column",
        "column-count",
    )

    fun title(section: AppSection): String = when (section) {
        AppSection.HOME -> "Home / Controls"
        AppSection.MODELS -> "Local Models"
        AppSection.SETTINGS -> "Settings & Appearance"
        AppSection.DIAGNOSTICS -> "Permissions / Diagnostics"
    }

    /**
     * Chrome for [section]. [decision] is accepted so callers can keep passing
     * the live fold result, and is ignored for the subtitle.
     */
    fun state(section: AppSection, decision: FoldDecision? = null): TopBarState {
        // Fold posture still drives pane layout. The top bar never prints it.
        return TopBarState(
            title = title(section),
            subtitle = null,
            menuItems = menuItems,
        )
    }

    fun showsDebugPosture(state: TopBarState): Boolean {
        val blob = buildString {
            append(state.title)
            state.subtitle?.let {
                append(' ')
                append(it)
            }
        }
        return debugPostureMarkers.any { blob.contains(it, ignoreCase = true) }
    }
}
