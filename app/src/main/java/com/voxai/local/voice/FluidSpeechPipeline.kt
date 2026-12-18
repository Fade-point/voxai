package com.voxai.local.voice

import com.voxai.local.core.voice.SttBackend
import com.voxai.local.core.voice.selectStt

class FluidSpeechPipeline {
    val nativeLoaded: Boolean by lazy { sherpaAvailable() }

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
