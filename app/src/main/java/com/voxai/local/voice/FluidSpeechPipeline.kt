package com.voxai.local.voice

import com.voxai.local.core.voice.SttBackend
import com.voxai.local.core.voice.selectStt

/**
 * Chooses Fluid or the Android recognizer.
 *
 * [nativeLoaded] is true when the sherpa `OfflineRecognizer` class is on the classpath.
 */
class FluidSpeechPipeline {
    val nativeLoaded: Boolean by lazy { sherpaAvailable() }

    /** Fluid only when [filesReady] and [nativeLoaded] are both true. */
    fun select(filesReady: Boolean, androidRecognizerAvailable: Boolean): SttBackend {
        return selectStt(filesReady, nativeLoaded, androidRecognizerAvailable)
    }

    private fun sherpaAvailable(): Boolean {
        return try {
            Class.forName("com.k2fsa.sherpa.onnx.OfflineRecognizer")
            true
        } catch (_: Throwable) {
            false
        }
    }
}
