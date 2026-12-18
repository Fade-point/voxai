package com.voxai.local.voice

import com.voxai.local.core.voice.EnergyVad
import com.voxai.local.core.voice.SttBackend
import com.voxai.local.core.voice.selectStt

class FluidSpeechPipeline {
    private val vad = EnergyVad()

    val nativeLoaded: Boolean = false

    fun select(filesReady: Boolean, androidRecognizerAvailable: Boolean): SttBackend {
        return selectStt(filesReady, nativeLoaded, androidRecognizerAvailable)
    }

    fun accept(pcm: ShortArray): EnergyVad.Event {
        if (!nativeLoaded) return EnergyVad.Event.QUIET
        return vad.accept(pcm)
    }
}
