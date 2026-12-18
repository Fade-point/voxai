package com.voxai.local.core

import com.voxai.local.core.theme.Contrast
import com.voxai.local.core.theme.FeedbackMarks
import com.voxai.local.core.theme.KeyValueStore
import com.voxai.local.core.theme.ThemeMode
import com.voxai.local.core.theme.ThemeSettings
import com.voxai.local.core.theme.VoxPalettes
import com.voxai.local.core.theme.isSystemDark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    @Test
    fun themePreferenceRoundTripsAndIgnoresUnknownValues() {
        val store = MemoryStore()
        val settings = ThemeSettings(store)
        assertEquals(ThemeMode.SYSTEM, settings.get())

        for (mode in ThemeMode.entries) {
            settings.set(mode)
            assertEquals(mode.stored, store.raw(ThemeSettings.KEY))
            assertEquals(mode, ThemeSettings(store).get())
        }

        store.putString(ThemeSettings.KEY, " Bright ")
        assertEquals(ThemeMode.BRIGHT, settings.get())
        store.putString(ThemeSettings.KEY, "DARK")
        assertEquals(ThemeMode.DARK, settings.get())
        store.putString(ThemeSettings.KEY, "System")
        assertEquals(ThemeMode.SYSTEM, settings.get())
        store.putString(ThemeSettings.KEY, "nope")
        assertEquals(ThemeMode.SYSTEM, settings.get())
        store.putString(ThemeSettings.KEY, "")
        assertEquals(ThemeMode.SYSTEM, settings.get())
    }

    @Test
    fun themeWriteDoesNotTouchOtherKeys() {
        val store = MemoryStore()
        store.putString("onboarding_done", "true")
        store.putString("listening", "true")
        val settings = ThemeSettings(store)
        settings.set(ThemeMode.BRIGHT)
        settings.set(ThemeMode.DARK)
        settings.set(ThemeMode.SYSTEM)
        assertEquals("true", store.raw("onboarding_done"))
        assertEquals("true", store.raw("listening"))
        assertEquals(ThemeMode.SYSTEM, settings.get())
        assertEquals(setOf("onboarding_done", "listening", ThemeSettings.KEY), store.keys())
    }

    @Test
    fun themeOrderIsBrightDarkSystem() {
        assertEquals(listOf(ThemeMode.BRIGHT, ThemeMode.DARK, ThemeMode.SYSTEM), ThemeMode.entries)
    }

    @Test
    fun themeResolvesAgainstSystemDarkMode() {
        assertEquals(false, ThemeMode.BRIGHT.resolveDark(systemDark = true))
        assertEquals(false, ThemeMode.BRIGHT.resolveDark(systemDark = false))
        assertEquals(true, ThemeMode.DARK.resolveDark(systemDark = true))
        assertEquals(true, ThemeMode.DARK.resolveDark(systemDark = false))
        assertEquals(true, ThemeMode.SYSTEM.resolveDark(systemDark = true))
        assertEquals(false, ThemeMode.SYSTEM.resolveDark(systemDark = false))

        assertEquals(VoxPalettes.light, VoxPalettes.forMode(ThemeMode.BRIGHT, systemDark = true))
        assertEquals(VoxPalettes.light, VoxPalettes.forMode(ThemeMode.BRIGHT, systemDark = false))
        assertEquals(VoxPalettes.dark, VoxPalettes.forMode(ThemeMode.DARK, systemDark = false))
        assertEquals(VoxPalettes.dark, VoxPalettes.forMode(ThemeMode.DARK, systemDark = true))
        assertEquals(VoxPalettes.dark, VoxPalettes.forMode(ThemeMode.SYSTEM, systemDark = true))
        assertEquals(VoxPalettes.light, VoxPalettes.forMode(ThemeMode.SYSTEM, systemDark = false))
    }

    @Test
    fun systemNightBitMatchesAndroidUiMode() {
        assertTrue(isSystemDark(0x20))
        assertTrue(isSystemDark(0x21))
        assertEquals(false, isSystemDark(0x10))
        assertEquals(false, isSystemDark(0x11))
        assertEquals(false, isSystemDark(0x00))
        assertEquals(false, isSystemDark(0x30))
    }

    @Test
    fun lightAndDarkPalettesMeetContrastAndPointTheRightWay() {
        assertReadable("light", VoxPalettes.light.gaps())
        assertReadable("dark", VoxPalettes.dark.gaps())
        assertReadable("feedback", FeedbackMarks.gaps())
        assertNotEquals(VoxPalettes.light, VoxPalettes.dark)
        assertTrue(Contrast.luminance(VoxPalettes.light.onSurface) < Contrast.luminance(VoxPalettes.light.surface))
        assertTrue(Contrast.luminance(VoxPalettes.dark.onSurface) > Contrast.luminance(VoxPalettes.dark.surface))
        assertTrue(Contrast.luminance(VoxPalettes.light.onPill) < Contrast.luminance(VoxPalettes.light.pill))
        assertTrue(Contrast.luminance(VoxPalettes.dark.onPill) > Contrast.luminance(VoxPalettes.dark.pill))
        assertTrue(Contrast.ratio(VoxPalettes.dark.onStop, VoxPalettes.dark.stop) >= Contrast.BODY)
        assertTrue(Contrast.ratio(VoxPalettes.light.onStop, VoxPalettes.light.stop) >= Contrast.BODY)
    }

    @Test
    fun repairLeavesPassingPalettesUntouched() {
        assertEquals(VoxPalettes.light, VoxPalettes.repair(VoxPalettes.light, VoxPalettes.dark))
        assertEquals(VoxPalettes.dark, VoxPalettes.repair(VoxPalettes.dark, VoxPalettes.light))
    }

    @Test
    fun repairFixesDarkTextOnDarkSurfacesWithoutDroppingThePill() {
        val broken = VoxPalettes.dark.copy(
            onSurface = VoxPalettes.dark.surface,
            onSurfaceVariant = VoxPalettes.dark.surfaceContainerHigh,
            onBackground = VoxPalettes.dark.background,
            pillMuted = VoxPalettes.dark.pill,
        )
        val fixed = VoxPalettes.repair(broken, VoxPalettes.dark)
        assertReadable("repaired dark text", fixed.gaps())
        assertEquals(VoxPalettes.dark.onSurface, fixed.onSurface)
        assertEquals(VoxPalettes.dark.pill, fixed.pill)
        assertEquals(VoxPalettes.dark.onPill, fixed.onPill)
        assertTrue(Contrast.luminance(fixed.onSurface) > Contrast.luminance(fixed.surface))
    }

    @Test
    fun repairFixesLightTextOnLightSurfaces() {
        val broken = VoxPalettes.light.copy(
            onSurface = VoxPalettes.light.surface,
            onSurfaceVariant = VoxPalettes.light.surfaceContainerHigh,
            primary = VoxPalettes.light.surface,
            onPrimary = VoxPalettes.light.surface,
        )
        val fixed = VoxPalettes.repair(broken, VoxPalettes.light)
        assertReadable("repaired light text", fixed.gaps())
        assertTrue(Contrast.ratio(fixed.onSurface, fixed.surfaceContainerHigh) >= Contrast.BODY)
        assertTrue(Contrast.ratio(fixed.primary, fixed.surface) >= Contrast.BODY)
        assertTrue(Contrast.ratio(fixed.onPrimary, fixed.primary) >= Contrast.BODY)
        assertTrue(Contrast.luminance(fixed.onSurface) < Contrast.luminance(fixed.surface))
    }

    @Test
    fun repairFallsBackWhenNoForegroundCanSaveTheSurfaces() {
        val gray = 0xFF777777.toInt()
        val flat = VoxPalettes.dark.copy(
            background = gray,
            onBackground = gray,
            surface = gray,
            onSurface = gray,
            surfaceVariant = gray,
            onSurfaceVariant = gray,
            surfaceContainerLowest = gray,
            surfaceContainerLow = gray,
            surfaceContainer = gray,
            surfaceContainerHigh = gray,
            surfaceContainerHighest = gray,
            surfaceBright = gray,
            surfaceDim = gray,
            primary = gray,
            onPrimary = gray,
            primaryContainer = gray,
            onPrimaryContainer = gray,
            secondary = gray,
            onSecondary = gray,
            secondaryContainer = gray,
            onSecondaryContainer = gray,
            tertiary = gray,
            onTertiary = gray,
            tertiaryContainer = gray,
            onTertiaryContainer = gray,
            error = gray,
            onError = gray,
            errorContainer = gray,
            onErrorContainer = gray,
            outline = gray,
            inverseSurface = gray,
            inverseOnSurface = gray,
            inversePrimary = gray,
            pill = gray,
            onPill = gray,
            pillMuted = gray,
            answer = gray,
            onAnswer = gray,
            waveIdle = gray,
            waveActive = gray,
            waveActiveAlt = gray,
            stop = gray,
            onStop = gray,
            warning = gray,
        )
        val fixed = VoxPalettes.repair(flat, VoxPalettes.dark)
        assertEquals(VoxPalettes.dark, fixed)
        assertReadable("fallback dark", fixed.gaps())
    }

    private fun assertReadable(label: String, gaps: List<com.voxai.local.core.theme.ContrastGap>) {
        assertTrue(label + "\n" + gaps.joinToString("\n"), gaps.isEmpty())
    }

    private class MemoryStore : KeyValueStore {
        private val values = HashMap<String, String>()

        override fun getString(key: String, defaultValue: String?): String? = values[key] ?: defaultValue

        override fun putString(key: String, value: String) {
            values[key] = value
        }

        fun raw(key: String): String? = values[key]

        fun keys(): Set<String> = values.keys
    }
}
