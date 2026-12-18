package com.voxai.local.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.voxai.local.core.theme.VoxPalette

internal fun VoxPalette.toColorScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary.asColor(),
        onPrimary = onPrimary.asColor(),
        primaryContainer = primaryContainer.asColor(),
        onPrimaryContainer = onPrimaryContainer.asColor(),
        inversePrimary = inversePrimary.asColor(),
        secondary = secondary.asColor(),
        onSecondary = onSecondary.asColor(),
        secondaryContainer = secondaryContainer.asColor(),
        onSecondaryContainer = onSecondaryContainer.asColor(),
        tertiary = tertiary.asColor(),
        onTertiary = onTertiary.asColor(),
        tertiaryContainer = tertiaryContainer.asColor(),
        onTertiaryContainer = onTertiaryContainer.asColor(),
        background = background.asColor(),
        onBackground = onBackground.asColor(),
        surface = surface.asColor(),
        onSurface = onSurface.asColor(),
        surfaceVariant = surfaceVariant.asColor(),
        onSurfaceVariant = onSurfaceVariant.asColor(),
        surfaceTint = primary.asColor(),
        inverseSurface = inverseSurface.asColor(),
        inverseOnSurface = inverseOnSurface.asColor(),
        error = error.asColor(),
        onError = onError.asColor(),
        errorContainer = errorContainer.asColor(),
        onErrorContainer = onErrorContainer.asColor(),
        outline = outline.asColor(),
        outlineVariant = outlineVariant.asColor(),
        scrim = scrim.asColor(),
        surfaceBright = surfaceBright.asColor(),
        surfaceDim = surfaceDim.asColor(),
        surfaceContainer = surfaceContainer.asColor(),
        surfaceContainerHigh = surfaceContainerHigh.asColor(),
        surfaceContainerHighest = surfaceContainerHighest.asColor(),
        surfaceContainerLow = surfaceContainerLow.asColor(),
        surfaceContainerLowest = surfaceContainerLowest.asColor(),
    )
}

internal fun ColorScheme.toPalette(overlay: VoxPalette): VoxPalette = overlay.copy(
    background = background.packed(),
    onBackground = onBackground.packed(),
    surface = surface.packed(),
    onSurface = onSurface.packed(),
    surfaceVariant = surfaceVariant.packed(),
    onSurfaceVariant = onSurfaceVariant.packed(),
    surfaceContainerLowest = surfaceContainerLowest.packed(),
    surfaceContainerLow = surfaceContainerLow.packed(),
    surfaceContainer = surfaceContainer.packed(),
    surfaceContainerHigh = surfaceContainerHigh.packed(),
    surfaceContainerHighest = surfaceContainerHighest.packed(),
    surfaceBright = surfaceBright.packed(),
    surfaceDim = surfaceDim.packed(),
    primary = primary.packed(),
    onPrimary = onPrimary.packed(),
    primaryContainer = primaryContainer.packed(),
    onPrimaryContainer = onPrimaryContainer.packed(),
    secondary = secondary.packed(),
    onSecondary = onSecondary.packed(),
    secondaryContainer = secondaryContainer.packed(),
    onSecondaryContainer = onSecondaryContainer.packed(),
    tertiary = tertiary.packed(),
    onTertiary = onTertiary.packed(),
    tertiaryContainer = tertiaryContainer.packed(),
    onTertiaryContainer = onTertiaryContainer.packed(),
    error = error.packed(),
    onError = onError.packed(),
    errorContainer = errorContainer.packed(),
    onErrorContainer = onErrorContainer.packed(),
    outline = outline.packed(),
    outlineVariant = outlineVariant.packed(),
    inverseSurface = inverseSurface.packed(),
    inverseOnSurface = inverseOnSurface.packed(),
    inversePrimary = inversePrimary.packed(),
    scrim = scrim.packed(),
)

private fun Int.asColor(): Color = Color(this)

private fun Color.packed(): Int = toArgb() or 0xFF000000.toInt()
