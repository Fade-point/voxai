package com.voxai.local.core.theme

data class VoxPalette(
    val background: Int,
    val onBackground: Int,
    val surface: Int,
    val onSurface: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val surfaceContainerLowest: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val surfaceBright: Int,
    val surfaceDim: Int,
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val onSecondary: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiary: Int,
    val onTertiary: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val error: Int,
    val onError: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val outline: Int,
    val outlineVariant: Int,
    val inverseSurface: Int,
    val inverseOnSurface: Int,
    val inversePrimary: Int,
    val scrim: Int,
    val pill: Int,
    val onPill: Int,
    val pillMuted: Int,
    val answer: Int,
    val onAnswer: Int,
    val waveIdle: Int,
    val waveActive: Int,
    val waveActiveAlt: Int,
    val stop: Int,
    val onStop: Int,
    val warning: Int,
) {
    fun gaps(): List<ContrastGap> = toneRoles.flatMap { role ->
        val foreground = role.foreground(this)
        role.backgrounds(this).mapNotNull { background ->
            val ratio = Contrast.ratio(foreground, background)
            if (ratio < role.minimum) {
                ContrastGap(role.name, ratio, role.minimum)
            } else {
                null
            }
        }
    }
}

object VoxPalettes {
    val light: VoxPalette = VoxPalette(
        background = c(0xFFF4F0FF),
        onBackground = c(0xFF171326),
        surface = c(0xFFFCFAFF),
        onSurface = c(0xFF171326),
        surfaceVariant = c(0xFFE4DCF6),
        onSurfaceVariant = c(0xFF3C3654),
        surfaceContainerLowest = c(0xFFFFFFFF),
        surfaceContainerLow = c(0xFFF3EEFF),
        surfaceContainer = c(0xFFECE6FB),
        surfaceContainerHigh = c(0xFFE4DCF6),
        surfaceContainerHighest = c(0xFFD9D0F0),
        surfaceBright = c(0xFFFCFAFF),
        surfaceDim = c(0xFFD9D0F0),
        primary = c(0xFF3A36C9),
        onPrimary = c(0xFFFFFFFF),
        primaryContainer = c(0xFFE0DEFF),
        onPrimaryContainer = c(0xFF16125A),
        secondary = c(0xFF0B6B62),
        onSecondary = c(0xFFFFFFFF),
        secondaryContainer = c(0xFFC8F3EA),
        onSecondaryContainer = c(0xFF04332E),
        tertiary = c(0xFF8A4A00),
        onTertiary = c(0xFFFFFFFF),
        tertiaryContainer = c(0xFFFFE0B8),
        onTertiaryContainer = c(0xFF3A1E00),
        error = c(0xFF9B1C16),
        onError = c(0xFFFFFFFF),
        errorContainer = c(0xFFFFDAD6),
        onErrorContainer = c(0xFF410002),
        outline = c(0xFF5B5474),
        outlineVariant = c(0xFFC4BBD8),
        inverseSurface = c(0xFF2C2740),
        inverseOnSurface = c(0xFFF6F2FF),
        inversePrimary = c(0xFFC5C3FF),
        scrim = c(0xFF000000),
        pill = c(0xFFF8F5FF),
        onPill = c(0xFF171326),
        pillMuted = c(0xFF3C3654),
        answer = c(0xFFE8F7F3),
        onAnswer = c(0xFF10241F),
        waveIdle = c(0xFF5A5474),
        waveActive = c(0xFF0B6B62),
        waveActiveAlt = c(0xFF3A36C9),
        stop = c(0xFFD32F4A),
        onStop = c(0xFFFFFFFF),
        warning = c(0xFF8A4A00),
    )

    val dark: VoxPalette = VoxPalette(
        background = c(0xFF0C0A18),
        onBackground = c(0xFFF6F2FF),
        surface = c(0xFF121022),
        onSurface = c(0xFFF4F0FF),
        surfaceVariant = c(0xFF2C2744),
        onSurfaceVariant = c(0xFFD2CBE8),
        surfaceContainerLowest = c(0xFF080712),
        surfaceContainerLow = c(0xFF16132A),
        surfaceContainer = c(0xFF1C1833),
        surfaceContainerHigh = c(0xFF241F3E),
        surfaceContainerHighest = c(0xFF2E2850),
        surfaceBright = c(0xFF3A3460),
        surfaceDim = c(0xFF0C0A18),
        primary = c(0xFFC5C3FF),
        onPrimary = c(0xFF1C1768),
        primaryContainer = c(0xFF2E2A8A),
        onPrimaryContainer = c(0xFFE4E2FF),
        secondary = c(0xFF7EE0CF),
        onSecondary = c(0xFF04332E),
        secondaryContainer = c(0xFF0E4A44),
        onSecondaryContainer = c(0xFFC8F3EA),
        tertiary = c(0xFFFFC56E),
        onTertiary = c(0xFF3A2200),
        tertiaryContainer = c(0xFF5A3808),
        onTertiaryContainer = c(0xFFFFE0B8),
        error = c(0xFFFFB4AB),
        onError = c(0xFF690005),
        errorContainer = c(0xFF93000A),
        onErrorContainer = c(0xFFFFDAD6),
        outline = c(0xFFB0A8C8),
        outlineVariant = c(0xFF433C5C),
        inverseSurface = c(0xFFE8E2F6),
        inverseOnSurface = c(0xFF1C1830),
        inversePrimary = c(0xFF3A36C9),
        scrim = c(0xFF000000),
        pill = c(0xFF1C1833),
        onPill = c(0xFFF6F2FF),
        pillMuted = c(0xFFD2CBE8),
        answer = c(0xFF14332E),
        onAnswer = c(0xFFE8F7F3),
        waveIdle = c(0xFFB8B0D0),
        waveActive = c(0xFF7EE0CF),
        waveActiveAlt = c(0xFFFF8FB3),
        stop = c(0xFFFF5A6E),
        onStop = c(0xFF3B0410),
        warning = c(0xFFFFC56E),
    )

    fun forMode(mode: ThemeMode, systemDark: Boolean): VoxPalette =
        if (mode.resolveDark(systemDark)) dark else light

    fun repair(source: VoxPalette, fallback: VoxPalette): VoxPalette {
        var current = source
        for (role in toneRoles) {
            val chosen = Contrast.readableForeground(
                candidate = role.foreground(current),
                fallback = role.foreground(fallback),
                backgrounds = role.backgrounds(current),
                minimum = role.minimum,
            )
            current = role.assign(current, chosen)
        }
        return if (current.gaps().isEmpty()) current else fallback
    }
}

private class ToneRole(
    val name: String,
    val minimum: Double,
    val foreground: (VoxPalette) -> Int,
    val backgrounds: (VoxPalette) -> List<Int>,
    val assign: (VoxPalette, Int) -> VoxPalette,
)

private fun surfaces(palette: VoxPalette): List<Int> = listOf(
    palette.background,
    palette.surface,
    palette.surfaceVariant,
    palette.surfaceContainerLowest,
    palette.surfaceContainerLow,
    palette.surfaceContainer,
    palette.surfaceContainerHigh,
    palette.surfaceContainerHighest,
    palette.surfaceBright,
    palette.surfaceDim,
)

private val toneRoles: List<ToneRole> = listOf(
    ToneRole("primary", Contrast.BODY, { it.primary }, ::surfaces) { palette, value ->
        palette.copy(primary = value)
    },
    ToneRole("error", Contrast.BODY, { it.error }, ::surfaces) { palette, value ->
        palette.copy(error = value)
    },
    ToneRole("stop", Contrast.UI, { it.stop }, { listOf(it.pill) }) { palette, value ->
        palette.copy(stop = value)
    },
    ToneRole("warning", Contrast.UI, { it.warning }, { listOf(it.pill, it.answer) }) { palette, value ->
        palette.copy(warning = value)
    },
    ToneRole("waveIdle", Contrast.UI, { it.waveIdle }, { listOf(it.pill) }) { palette, value ->
        palette.copy(waveIdle = value)
    },
    ToneRole("waveActive", Contrast.UI, { it.waveActive }, { listOf(it.pill) }) { palette, value ->
        palette.copy(waveActive = value)
    },
    ToneRole("waveActiveAlt", Contrast.UI, { it.waveActiveAlt }, { listOf(it.pill) }) { palette, value ->
        palette.copy(waveActiveAlt = value)
    },
    ToneRole(
        "outline",
        Contrast.UI,
        { it.outline },
        { listOf(it.surface, it.surfaceContainerHigh, it.surfaceContainerLowest) },
    ) { palette, value ->
        palette.copy(outline = value)
    },
    ToneRole("inversePrimary", Contrast.UI, { it.inversePrimary }, { listOf(it.inverseSurface) }) { palette, value ->
        palette.copy(inversePrimary = value)
    },
    ToneRole("onBackground", Contrast.BODY, { it.onBackground }, { listOf(it.background) }) { palette, value ->
        palette.copy(onBackground = value)
    },
    ToneRole("onSurface", Contrast.BODY, { it.onSurface }, ::surfaces) { palette, value ->
        palette.copy(onSurface = value)
    },
    ToneRole("onSurfaceVariant", Contrast.BODY, { it.onSurfaceVariant }, ::surfaces) { palette, value ->
        palette.copy(onSurfaceVariant = value)
    },
    ToneRole("onPrimary", Contrast.BODY, { it.onPrimary }, { listOf(it.primary) }) { palette, value ->
        palette.copy(onPrimary = value)
    },
    ToneRole(
        "onPrimaryContainer",
        Contrast.BODY,
        { it.onPrimaryContainer },
        { listOf(it.primaryContainer) },
    ) { palette, value ->
        palette.copy(onPrimaryContainer = value)
    },
    ToneRole("onSecondary", Contrast.BODY, { it.onSecondary }, { listOf(it.secondary) }) { palette, value ->
        palette.copy(onSecondary = value)
    },
    ToneRole(
        "onSecondaryContainer",
        Contrast.BODY,
        { it.onSecondaryContainer },
        { listOf(it.secondaryContainer) },
    ) { palette, value ->
        palette.copy(onSecondaryContainer = value)
    },
    ToneRole("onTertiary", Contrast.BODY, { it.onTertiary }, { listOf(it.tertiary) }) { palette, value ->
        palette.copy(onTertiary = value)
    },
    ToneRole(
        "onTertiaryContainer",
        Contrast.BODY,
        { it.onTertiaryContainer },
        { listOf(it.tertiaryContainer) },
    ) { palette, value ->
        palette.copy(onTertiaryContainer = value)
    },
    ToneRole("onError", Contrast.BODY, { it.onError }, { listOf(it.error) }) { palette, value ->
        palette.copy(onError = value)
    },
    ToneRole(
        "onErrorContainer",
        Contrast.BODY,
        { it.onErrorContainer },
        { listOf(it.errorContainer) },
    ) { palette, value ->
        palette.copy(onErrorContainer = value)
    },
    ToneRole(
        "inverseOnSurface",
        Contrast.BODY,
        { it.inverseOnSurface },
        { listOf(it.inverseSurface) },
    ) { palette, value ->
        palette.copy(inverseOnSurface = value)
    },
    ToneRole("onPill", Contrast.BODY, { it.onPill }, { listOf(it.pill) }) { palette, value ->
        palette.copy(onPill = value)
    },
    ToneRole("pillMuted", Contrast.BODY, { it.pillMuted }, { listOf(it.pill) }) { palette, value ->
        palette.copy(pillMuted = value)
    },
    ToneRole("onAnswer", Contrast.BODY, { it.onAnswer }, { listOf(it.answer) }) { palette, value ->
        palette.copy(onAnswer = value)
    },
    ToneRole("onStop", Contrast.BODY, { it.onStop }, { listOf(it.stop) }) { palette, value ->
        palette.copy(onStop = value)
    },
)

private fun c(value: Long): Int = value.toInt()
