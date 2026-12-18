package com.voxai.local.ui

/**
 * Snapshot rendered by the home screen and the overlay pill.
 *
 * [partial] is live speech. [transcript] is the last finished utterance.
 * [confirming] is the five-second wait. [flashToken] increments to request a red flash.
 */
data class VoxUiState(
    val listening: Boolean = false,
    val partial: String = "",
    val transcript: String = "",
    val status: String = "Ready on this phone",
    val latencyLabel: String = "",
    val answer: String = "",
    val confirming: Boolean = false,
    val confirmBanner: String = "",
    val confirmFraction: Float = 0f,
    val flashToken: Int = 0,
    val sttLine: String = "Android speech recognizer",
    val inferenceLine: String = "Checking hardware…",
    val ramLine: String = "",
    val modelLine: String = "Checking local models…",
    val accessibilityOn: Boolean = false,
    val overlayGranted: Boolean = false,
    val micGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val importing: Boolean = false,
    val modelsRevision: Int = 0,
)
