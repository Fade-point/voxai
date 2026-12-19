package com.voxai.local.core.voice

/** sherpa-onnx Fluid Speech Pro feature and thread counts for this phone. */
object FluidAsrConfig {
    const val SAMPLE_RATE = 16_000
    const val FEATURE_DIM = 128
    const val NUM_THREADS = 4
    const val VAD_WINDOW = 512
    const val DECODE_QUEUE_LIMIT = 4
}

/** Live Fluid capture phases shown on the overlay and in Diagnostics. */
enum class FluidListenPhase(val label: String) {
    IDLE("Idle"),
    LOADING("Loading Fluid Speech Pro…"),
    LISTENING("Listening"),
    HEARING("Hearing speech…"),
    TRANSCRIBING("Transcribing…"),
}

/**
 * Session start order.
 *
 * [listeningSnapshot] must be applied before the speech controller starts so a
 * synchronous [onEngineNotice] is not overwritten by "Listening".
 */
object SessionListenStart {
    const val LISTENING_STATUS = "Listening"

    data class Snapshot(
        val listening: Boolean,
        val status: String,
        val partial: String,
    )

    fun listeningSnapshot(): Snapshot = Snapshot(
        listening = true,
        status = LISTENING_STATUS,
        partial = "",
    )

    fun afterNotice(started: Snapshot, notice: String): Snapshot {
        return started.copy(status = notice)
    }
}

/** Stage names reported when Fluid capture fails. */
object FluidFailureStage {
    const val LOAD = "fluid.load"
    const val VAD = "fluid.vad"
    const val DECODE = "fluid.decode"
    const val AUDIO = "fluid.audio"

    fun notice(stage: String, type: String, message: String): String {
        val kind = type.trim().ifBlank { "Error" }
        val detail = message.replace('\n', ' ').trim().take(160)
        return if (detail.isBlank()) "$stage · $kind" else "$stage · $kind: $detail"
    }

    fun emptyDecodeNotice(): String = "fluid.decode · decode returned empty text"
}

/**
 * Capture-thread cleanup contract.
 *
 * A pump failure always stops and releases AudioRecord, then falls back.
 */
object FluidPumpCleanup {
    fun shouldReleaseAudioRecord(): Boolean = true

    fun fallbackAfterPumpFailure(androidAvailable: Boolean): ActiveSttEngine {
        return SttFallback.afterFluidFailure(androidAvailable)
    }
}
