package com.voxai.local.core.voice

import kotlin.math.sqrt

/** Which recognizer should own the microphone. The two recognizers are not open together. */
enum class SttBackend {
    FLUID_ONNX,
    ANDROID_RECOGNIZER,
    NONE,
}

/**
 * Fluid wins only when its files and the sherpa class are both available.
 * Otherwise the Android recognizer is used when the device has one.
 */
fun selectStt(
    fluidFilesReady: Boolean,
    fluidNativeLoaded: Boolean,
    androidRecognizerAvailable: Boolean,
): SttBackend {
    if (fluidFilesReady && fluidNativeLoaded) return SttBackend.FLUID_ONNX
    if (androidRecognizerAvailable) return SttBackend.ANDROID_RECOGNIZER
    return SttBackend.NONE
}

/**
 * RMS speech segmenter used by unit tests.
 *
 * The microphone path does not use this class. Fluid speech uses Silero VAD.
 * Defaults: 16 kHz, RMS 0.03, 200 ms of speech to start, 500 ms of silence to end.
 */
class EnergyVad(
    private val sampleRate: Int = 16_000,
    private val thresholdRms: Double = 0.03,
    private val minSpeechMs: Int = 200,
    private val silenceHangMs: Int = 500,
) {
    /** Frame classification. [SPEECH_START] and [SPEECH_END] fire once per utterance. */
    enum class Event {
        QUIET,
        SPEECH_START,
        SPEECH,
        SPEECH_END,
    }

    private var speechMs = 0
    private var silenceMs = 0
    private var inSpeech = false

    /** Clear the speech and silence timers. */
    fun reset() {
        speechMs = 0
        silenceMs = 0
        inSpeech = false
    }

    /** Classify one PCM16 frame. An empty frame does not change timers. */
    fun accept(pcm: ShortArray): Event {
        if (pcm.isEmpty()) return if (inSpeech) Event.SPEECH else Event.QUIET
        val frameMs = (pcm.size * 1000.0 / sampleRate).toInt().coerceAtLeast(1)
        if (rms(pcm) >= thresholdRms) {
            speechMs += frameMs
            silenceMs = 0
            if (!inSpeech && speechMs >= minSpeechMs) {
                inSpeech = true
                return Event.SPEECH_START
            }
            return if (inSpeech) Event.SPEECH else Event.QUIET
        }
        speechMs = 0
        if (!inSpeech) return Event.QUIET
        silenceMs += frameMs
        if (silenceMs >= silenceHangMs) {
            inSpeech = false
            silenceMs = 0
            return Event.SPEECH_END
        }
        return Event.SPEECH
    }

    companion object {
        /** Root-mean-square of PCM16 samples, scaled to 0..1. Empty input is 0. */
        fun rms(pcm: ShortArray): Double {
            if (pcm.isEmpty()) return 0.0
            var sum = 0.0
            for (sample in pcm) {
                val value = sample / 32768.0
                sum += value * value
            }
            return sqrt(sum / pcm.size)
        }
    }
}
