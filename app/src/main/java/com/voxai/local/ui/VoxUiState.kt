package com.voxai.local.ui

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
