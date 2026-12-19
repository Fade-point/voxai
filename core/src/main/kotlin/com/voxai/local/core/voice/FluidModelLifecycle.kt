package com.voxai.local.core.voice

/**
 * Generation and occupancy rules for Fluid model load, decode, and release.
 *
 * Native handles stay alive while [ensureInFlight] or [decodeInFlight] is true.
 * A callback is live only when its generation still matches and release was
 * not requested.
 */
class FluidModelLifecycle {
    var generation: Int = 0
        private set

    var loading: Boolean = false
        private set

    var released: Boolean = false
        private set

    var ensureInFlight: Boolean = false
        private set

    var decodeInFlight: Boolean = false
        private set

    fun beginStart(): Int {
        released = false
        generation += 1
        loading = true
        return generation
    }

    fun beginEnsure() {
        ensureInFlight = true
    }

    fun endEnsure(startedGeneration: Int) {
        ensureInFlight = false
        loading = false
        startedGeneration
    }

    fun beginDecode(): Boolean {
        if (released || ensureInFlight) return false
        decodeInFlight = true
        return true
    }

    fun endDecode() {
        decodeInFlight = false
    }

    fun pause(): Int {
        generation += 1
        return generation
    }

    fun requestRelease(): Int {
        released = true
        generation += 1
        return generation
    }

    fun canReleaseModels(): Boolean = !ensureInFlight && !decodeInFlight

    fun callbackLive(callbackGeneration: Int): Boolean {
        return callbackGeneration == generation && !released
    }

    fun loadLive(loadGeneration: Int): Boolean {
        return loadGeneration == generation && !released
    }
}
