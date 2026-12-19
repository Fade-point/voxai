package com.voxai.local.core

import com.voxai.local.core.fold.AppSection
import com.voxai.local.core.fold.FoldLayout
import com.voxai.local.core.fold.Hinge
import com.voxai.local.core.fold.HingeOrientation
import com.voxai.local.core.fold.HingeState
import com.voxai.local.core.fold.PaneMode
import com.voxai.local.core.fold.TopBarChrome
import com.voxai.local.core.fold.ZFold8
import com.voxai.local.core.safety.PrivacyNotice
import com.voxai.local.core.tutorial.TutorialGuide
import com.voxai.local.core.tutorial.TutorialMode
import com.voxai.local.core.tutorial.TutorialSession
import com.voxai.local.core.tutorial.TutorialStepId
import com.voxai.local.core.tutorial.TutorialTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorialGuideTest {
    @Test
    fun fourStepsCoverPrivacyPermissionsModelAndHowToUse() {
        assertEquals(4, TutorialGuide.steps.size)
        assertEquals(
            listOf(
                TutorialStepId.WELCOME,
                TutorialStepId.PERMISSIONS,
                TutorialStepId.MODEL,
                TutorialStepId.HOW_TO_USE,
            ),
            TutorialGuide.steps.map { it.id },
        )
        assertEquals(
            listOf(TutorialTone.INDIGO, TutorialTone.TEAL, TutorialTone.AMBER, TutorialTone.ROSE),
            TutorialGuide.steps.map { it.tone },
        )

        val welcome = TutorialGuide.step(0)
        assertTrue(welcome.title.contains("Welcome"))
        assertTrue(welcome.body.contains("100%"))
        assertTrue(welcome.body.contains("Hugging Face"))
        assertTrue(welcome.body.contains("on this phone"))

        val permissions = TutorialGuide.step(1)
        assertTrue(permissions.body.contains("Microphone"))
        assertTrue(permissions.body.contains("Accessibility"))
        assertTrue(permissions.body.contains("Overlay"))
        assertTrue(permissions.body.contains(PrivacyNotice.BODY))
        assertTrue(permissions.hint.contains("Allow restricted settings"))

        val model = TutorialGuide.step(2)
        assertTrue(model.body.contains("Sico-GUI-4B"))
        assertTrue(model.body.contains("Fluid Speech Pro"))
        assertTrue(model.body.contains("Search Hugging Face"))
        assertTrue(model.body.contains("Import Your Own"))
        assertTrue(model.body.contains("background"))

        val howTo = TutorialGuide.step(3)
        assertEquals(5, howTo.bullets.size)
        val howToText = howTo.bullets.joinToString(" ") { it.title + " " + it.body }
        assertTrue(howToText.contains("Start / Stop"))
        assertTrue(howToText.contains("waveform"))
        assertTrue(howToText.contains("semi-transparent"))
        assertTrue(howToText.contains("hamburger"))
        assertTrue(howToText.contains("Bright / Dark / System"))
        assertTrue(howToText.contains("5-second"))
        assertTrue(howToText.contains("OTP"))
    }

    @Test
    fun firstRunFinishMarksOnboardingDone() {
        val session = TutorialSession(onboardingDone = false)
        assertTrue(session.visible)
        assertEquals(TutorialMode.FIRST_RUN, session.mode)
        assertFalse(session.onboardingDone)
        assertEquals(0, session.step)

        session.next()
        session.next()
        session.next()
        assertEquals(3, session.step)
        session.next()
        assertEquals(3, session.step)
        session.back()
        assertEquals(2, session.step)
        session.goTo(99)
        assertEquals(3, session.step)

        session.finish()
        assertTrue(session.onboardingDone)
        assertFalse(session.visible)
        assertEquals(0, session.step)
    }

    @Test
    fun replayOpensWithoutResettingOnboardingAndClosesCleanly() {
        val session = TutorialSession(onboardingDone = true)
        assertTrue(session.onboardingDone)
        assertFalse(session.visible)

        session.openReplay()
        assertTrue(session.visible)
        assertTrue(session.replay)
        assertEquals(TutorialMode.REPLAY, session.mode)
        assertTrue(session.onboardingDone)
        assertEquals(0, session.step)

        session.next()
        assertEquals(1, session.step)
        session.closeReplay()
        assertFalse(session.visible)
        assertTrue(session.onboardingDone)
        assertEquals(0, session.step)

        session.openReplay()
        session.goTo(3)
        session.finish()
        assertFalse(session.visible)
        assertTrue(session.onboardingDone)
        assertFalse(session.replay)
    }

    @Test
    fun firstRunIgnoresCloseReplay() {
        val session = TutorialSession(onboardingDone = false)
        session.closeReplay()
        assertTrue(session.visible)
        assertFalse(session.onboardingDone)
        assertEquals(TutorialMode.FIRST_RUN, session.mode)
    }

    @Test
    fun topBarNeverShowsDebugPostureSubtitle() {
        val cover = FoldLayout.decide(ZFold8.coverWidthDp(), ZFold8.coverHeightDp(), hinge = null)
        val inner = FoldLayout.decide(
            ZFold8.innerWidthDp(),
            ZFold8.innerHeightDp(),
            Hinge(HingeOrientation.VERTICAL, HingeState.FLAT, separating = true),
        )
        val table = FoldLayout.decide(
            ZFold8.innerWidthDp(),
            ZFold8.innerHeightDp(),
            Hinge(HingeOrientation.HORIZONTAL, HingeState.HALF_OPENED, separating = true),
        )
        val book = FoldLayout.decide(
            900,
            700,
            Hinge(HingeOrientation.VERTICAL, HingeState.HALF_OPENED, separating = true),
        )
        assertEquals(PaneMode.SINGLE, cover.paneMode)
        assertEquals(PaneMode.TWO_PANE, inner.paneMode)
        assertEquals(PaneMode.TABLETOP, table.paneMode)
        assertEquals(PaneMode.TWO_PANE, book.paneMode)

        val decisions = listOf(cover, inner, table, book, null)
        for (section in AppSection.entries) {
            for (decision in decisions) {
                val state = TopBarChrome.state(section, decision)
                assertEquals(TopBarChrome.title(section), state.title)
                assertNull(state.subtitle)
                assertFalse(TopBarChrome.showsDebugPosture(state))
                assertTrue(state.menuItems.contains(TutorialGuide.VIEW_TUTORIAL))
                for (marker in TopBarChrome.debugPostureMarkers) {
                    assertFalse(state.title.contains(marker, ignoreCase = true))
                    assertFalse((state.subtitle ?: "").contains(marker, ignoreCase = true))
                }
            }
        }
        assertEquals(
            listOf(
                "Home / Controls",
                "Local Models",
                "Settings & Appearance",
                "Permissions / Diagnostics",
                "View tutorial",
            ),
            TopBarChrome.menuItems,
        )
        assertEquals("View tutorial", TutorialGuide.VIEW_TUTORIAL)
        assertTrue(TutorialGuide.SETTINGS_TUTORIAL_BODY.contains("does not reset onboarding"))
    }
}
