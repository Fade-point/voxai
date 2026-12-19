package com.voxai.local.core.voice

/** Which speech engine currently owns, or last owned, the microphone. */
enum class ActiveSttEngine {
    FLUID,
    ANDROID,
    NONE,
}

/**
 * Live engine readiness and the last failure for Diagnostics and the overlay.
 *
 * Empty [lastError] means that engine has not failed since the last successful
 * probe or start.
 */
data class EngineDiagnostics(
    val micGranted: Boolean = false,
    val micLevel: Float = 0f,
    val vadSpeech: Boolean = false,
    val vadLine: String = "Idle",
    val fluidFilesReady: Boolean = false,
    val fluidNativeLoaded: Boolean = false,
    val activeEngine: ActiveSttEngine = ActiveSttEngine.NONE,
    val sttInitOk: Boolean = false,
    val sttLastError: String = "",
    val visionFilesReady: Boolean = false,
    val visionBackend: String = "",
    val visionLastError: String = "",
    val selfTestReport: String = "",
    val selfTestBusy: Boolean = false,
) {
    fun micVadLine(): String {
        val permission = if (micGranted) "Mic allowed" else "Mic needed"
        val level = "RMS ${(micLevel.coerceIn(0f, 1f) * 100).toInt()}%"
        val vad = if (vadSpeech) "VAD speech" else vadLine.ifBlank { "VAD idle" }
        return "$permission · $level · $vad"
    }

    fun sttLine(): String {
        val engine = when (activeEngine) {
            ActiveSttEngine.FLUID -> "Fluid Speech Pro"
            ActiveSttEngine.ANDROID -> "Android fallback"
            ActiveSttEngine.NONE -> "No speech engine"
        }
        val files = if (fluidFilesReady) "Fluid files ready" else "Fluid files missing"
        val init = if (sttInitOk) "init ok" else "init pending"
        val error = sttLastError.ifBlank { "no error" }
        return "$engine · $files · $init · $error"
    }

    fun visionLine(): String {
        val files = if (visionFilesReady) "Sico-GUI-4B ready" else "Sico-GUI-4B not ready"
        val backend = visionBackend.ifBlank { "backend unknown" }
        val error = visionLastError.ifBlank { "no error" }
        return "$files · $backend · $error"
    }

    fun overlayCue(): String {
        if (sttLastError.isNotBlank()) return sttLastError
        if (visionLastError.isNotBlank()) return visionLastError
        return ""
    }
}

/**
 * Decide the next speech engine after a Fluid start or runtime failure.
 *
 * A Fluid failure never leaves the session without a recognizer when Android
 * speech is available.
 */
object SttFallback {
    fun afterFluidFailure(androidAvailable: Boolean): ActiveSttEngine {
        return if (androidAvailable) ActiveSttEngine.ANDROID else ActiveSttEngine.NONE
    }

    fun notice(reason: String): String {
        val detail = reason.trim().ifBlank { "Fluid Speech Pro failed" }
        return "$detail. Using Android speech recognition."
    }
}

/** One self-test row. */
data class SelfTestCheck(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

/** Combine file, STT, and vision probes into a scannable report. */
object EngineSelfTest {
    fun report(checks: List<SelfTestCheck>): String {
        if (checks.isEmpty()) return "Self-test did not run."
        return checks.joinToString("\n") { check ->
            val mark = if (check.passed) "PASS" else "FAIL"
            "$mark · ${check.name}: ${check.detail}"
        }
    }

    fun allPassed(checks: List<SelfTestCheck>): Boolean = checks.isNotEmpty() && checks.all { it.passed }
}
