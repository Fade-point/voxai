package com.voxai.local.ui

import com.voxai.local.core.catalog.HfModelCard
import com.voxai.local.core.model.DefaultModelCatalog

/**
 * Download and search state for the first-run step and the Local models screen.
 * Network work updates this only after the user taps a button.
 */
data class ModelSetupUi(
    val bundleTitle: String = "Sico-GUI-4B + Fluid Speech Pro",
    val bundleBytes: Long = DefaultModelCatalog.artifacts.sumOf { it.bytes },
    val bundleFiles: Int = DefaultModelCatalog.artifacts.size,
    val busy: Boolean = false,
    val fraction: Float = 0f,
    val label: String = "",
    val error: String = "",
    val warning: String = "",
    val offline: Boolean = false,
    val metered: Boolean = false,
    val hits: List<HfModelCard> = emptyList(),
    val activeVision: Boolean = false,
    val activeSpeech: Boolean = false,
)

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
    val overlayAttached: Boolean = false,
    val overlayDismissed: Boolean = false,
    val overlayDetail: String = "Not attached",
    val askDrawOverlay: Boolean = false,
    val askAccessibility: Boolean = false,
    val micGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val importing: Boolean = false,
    val modelsRevision: Int = 0,
    val micLevel: Float = 0f,
    val vadSpeech: Boolean = false,
    val vadLine: String = "Idle",
    val sttEngine: String = "Android speech recognizer",
    val sttError: String = "",
    val visionError: String = "",
    val selfTestReport: String = "",
    val selfTestBusy: Boolean = false,
    val engineCue: String = "",
)
