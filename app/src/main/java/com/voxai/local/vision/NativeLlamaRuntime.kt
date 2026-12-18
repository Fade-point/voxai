package com.voxai.local.vision

import com.voxai.local.core.device.ResourcePlan
import com.voxai.local.core.vision.RuntimeCapabilities

data class NativeStatus(
    val libraryLoaded: Boolean,
    val llamaLinked: Boolean,
    val hexagon: Boolean,
    val openCl: Boolean,
)

class NativeLlamaRuntime {
    fun prepare(plan: ResourcePlan): NativeStatus {
        if (!libraryLoaded) return NativeStatus(false, false, false, false)
        val probe = nativeProbe() ?: return NativeStatus(true, false, false, false)
        nativeConfigure(plan.threads, plan.contextTokens, plan.maxMemoryMb)
        nativeCacheResolve("system", "cold")
        val linked = probe.getOrElse(0) { 0 } == 1 && nativeStatus() == 0
        return NativeStatus(
            libraryLoaded = true,
            llamaLinked = linked,
            hexagon = probe.getOrElse(1) { 0 } == 1,
            openCl = probe.getOrElse(2) { 0 } == 1,
        )
    }

    fun capabilities(status: NativeStatus): RuntimeCapabilities {
        return RuntimeCapabilities(
            hexagonLibraryPresent = status.hexagon,
            openClLibraryPresent = status.openCl,
            llamaLinked = status.llamaLinked,
        )
    }

    fun validateGguf(path: String): Int {
        if (!libraryLoaded) return 1
        return nativeValidateGguf(path)
    }

    fun resetCache() {
        if (libraryLoaded) nativeResetCache()
    }

    fun generateOrNull(prompt: String): String? {
        if (!libraryLoaded) return null
        val probe = nativeProbe() ?: return null
        if (probe.getOrElse(0) { 0 } != 1 || nativeStatus() != 0) return null
        return nativeGenerate(prompt)
    }

    private external fun nativeProbe(): IntArray
    private external fun nativeValidateGguf(path: String): Int
    private external fun nativeConfigure(threads: Int, context: Int, memoryMb: Int): Int
    private external fun nativeCacheResolve(systemHash: String, imageHash: String): IntArray
    private external fun nativeResetCache()
    private external fun nativeStatus(): Int
    private external fun nativeGenerate(prompt: String): String?

    companion object {
        private val libraryLoaded: Boolean = try {
            System.loadLibrary("voxruntime")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }
}
