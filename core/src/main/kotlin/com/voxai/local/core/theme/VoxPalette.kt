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
        background = c(0xFFF5F7FB),
        onBackground = c(0xFF12151C),
        surface = c(0xFFFBFCFE),
        onSurface = c(0xFF141820),
        surfaceVariant = c(0xFFDCE3EE),
        onSurfaceVariant = c(0xFF3A4556),
        surfaceContainerLowest = c(0xFFFFFFFF),
        surfaceContainerLow = c(0xFFEEF2F8),
        surfaceContainer = c(0xFFE7EDF5),
        surfaceContainerHigh = c(0xFFE1E8F2),
        surfaceContainerHighest = c(0xFFD5DEEB),
        surfaceBright = c(0xFFFBFCFE),
        surfaceDim = c(0xFFD5DEEB),
        primary = c(0xFF0A4DB8),
        onPrimary = c(0xFFFFFFFF),
        primaryContainer = c(0xFFD6E4FF),
        onPrimaryContainer = c(0xFF041633),
        secondary = c(0xFF3C4E68),
        onSecondary = c(0xFFFFFFFF),
        secondaryContainer = c(0xFFD7E4F6),
        onSecondaryContainer = c(0xFF101A2B),
        tertiary = c(0xFF7A5200),
        onTertiary = c(0xFFFFFFFF),
        tertiaryContainer = c(0xFFFFE3B3),
        onTertiaryContainer = c(0xFF3A2700),
        error = c(0xFFBA1A1A),
        onError = c(0xFFFFFFFF),
        errorContainer = c(0xFFFFDAD6),
        onErrorContainer = c(0xFF410002),
        outline = c(0xFF5C6A7E),
        outlineVariant = c(0xFFB7C3D4),
        inverseSurface = c(0xFF2A303A),
        inverseOnSurface = c(0xFFF2F5FA),
        inversePrimary = c(0xFFB4D4FF),
        scrim = c(0xFF000000),
        pill = c(0xFFF7F9FC),
        onPill = c(0xFF12151C),
        pillMuted = c(0xFF3A4556),
        answer = c(0xFFE6EDF6),
        onAnswer = c(0xFF12151C),
        waveIdle = c(0xFF4E5E74),
        waveActive = c(0xFF0A4DB8),
        waveActiveAlt = c(0xFF0C6E86),
        stop = c(0xFFD32F2F),
        onStop = c(0xFFFFFFFF),
        warning = c(0xFF8A5A00),
    )

    val dark: VoxPalette = VoxPalette(
        background = c(0xFF0E1218),
        onBackground = c(0xFFF4F7FB),
        surface = c(0xFF12171F),
        onSurface = c(0xFFF2F5FA),
        surfaceVariant = c(0xFF2C3544),
        onSurfaceVariant = c(0xFFC9D4E4),
        surfaceContainerLowest = c(0xFF0A0D12),
        surfaceContainerLow = c(0xFF161C26),
        surfaceContainer = c(0xFF1B2330),
        surfaceContainerHigh = c(0xFF222B3B),
        surfaceContainerHighest = c(0xFF2C3648),
        surfaceBright = c(0xFF384256),
        surfaceDim = c(0xFF0E1218),
        primary = c(0xFFB4D4FF),
        onPrimary = c(0xFF04294A),
        primaryContainer = c(0xFF0E3A66),
        onPrimaryContainer = c(0xFFD6E8FF),
        secondary = c(0xFFC5D4EA),
        onSecondary = c(0xFF122033),
        secondaryContainer = c(0xFF2A384C),
        onSecondaryContainer = c(0xFFE4EEF9),
        tertiary = c(0xFFFFD37A),
        onTertiary = c(0xFF3A2A00),
        tertiaryContainer = c(0xFF4A3A10),
        onTertiaryContainer = c(0xFFFFE7B0),
        error = c(0xFFFFB4AB),
        onError = c(0xFF690005),
        errorContainer = c(0xFF93000A),
        onErrorContainer = c(0xFFFFDAD6),
        outline = c(0xFF9AABBF),
        outlineVariant = c(0xFF3D4A5E),
        inverseSurface = c(0xFFE4E9F1),
        inverseOnSurface = c(0xFF1A1F28),
        inversePrimary = c(0xFF0A4DB8),
        scrim = c(0xFF000000),
        pill = c(0xFF1E2430),
        onPill = c(0xFFF4F7FB),
        pillMuted = c(0xFFC5D2E4),
        answer = c(0xFF151B27),
        onAnswer = c(0xFFF4F7FB),
        waveIdle = c(0xFFA8B8CC),
        waveActive = c(0xFF3DDCFF),
        waveActiveAlt = c(0xFF8EB4FF),
        stop = c(0xFFD32F2F),
        onStop = c(0xFFFFFFFF),
        warning = c(0xFFF5C542),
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
