package com.voxai.local.core.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class ContrastGap(
    val name: String,
    val ratio: Double,
    val minimum: Double,
)

object Contrast {
    const val BODY = 4.5
    const val UI = 3.0

    private const val INK = 0xFF12151C.toInt()
    private const val PAPER = 0xFFF4F7FB.toInt()

    fun luminance(argb: Int): Double {
        val r = linearize(channel(argb, 16))
        val g = linearize(channel(argb, 8))
        val b = linearize(channel(argb, 0))
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun ratio(foreground: Int, background: Int): Double {
        val lighter = max(luminance(foreground), luminance(background))
        val darker = min(luminance(foreground), luminance(background))
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun readableForeground(
        candidate: Int,
        fallback: Int,
        backgrounds: List<Int>,
        minimum: Double,
    ): Int {
        if (backgrounds.all { ratio(candidate, it) >= minimum }) return candidate
        if (backgrounds.all { ratio(fallback, it) >= minimum }) return fallback
        val paper = backgrounds.minOf { ratio(PAPER, it) }
        val ink = backgrounds.minOf { ratio(INK, it) }
        return if (paper >= ink) PAPER else INK
    }

    private fun channel(argb: Int, shift: Int): Double = ((argb ushr shift) and 0xFF) / 255.0

    private fun linearize(srgb: Double): Double =
        if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
}
