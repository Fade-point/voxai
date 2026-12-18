package com.voxai.local.voice

/** Absolute paths of the four Fluid Speech Pro files. All four must exist before use. */
data class FluidFiles(
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val tokens: String,
)
