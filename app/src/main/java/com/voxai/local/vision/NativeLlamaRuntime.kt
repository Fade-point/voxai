package com.voxai.local.vision

import com.voxai.local.core.device.ResourcePlan
import com.voxai.local.core.vision.RuntimeCapabilities

/** Result of [NativeLlamaRuntime.prepare]. Flags come from `nativeProbe`. */
data class NativeStatus(
    val libraryLoaded: Boolean,
    val llamaLinked: Boolean,
    val hexagon: Boolean,
    val openCl: Boolean,
)

/**
 * Kotlin side of `libvoxruntime.so`.
 *
 * The library is loaded once. A missing library makes every call a no-op so the
 * rest of the app still runs the fast path and the accessibility tree.
 * JNI contracts and the KV cache live in `vox_runtime.cpp`.
 */
class NativeLlamaRuntime {
    /** Load probe flags and push [plan] into `nativeConfigure`. */
    fun prepare(plan: ResourcePlan): NativeStatus {
        if (!libraryLoaded) return NativeStatus(false, false, false, false)
        val probe = nativeProbe() ?: return NativeStatus(true, false, false, false)
        nativeConfigure(plan.threads, plan.contextTokens, plan.maxMemoryMb)
        val linked = probe.getOrElse(0) { 0 } == 1 && nativeStatus() == 0
        return NativeStatus(
            libraryLoaded = true,
            llamaLinked = linked,
            hexagon = probe.getOrElse(1) { 0 } == 1,
            openCl = probe.getOrElse(2) { 0 } == 1,
        )
    }

    /** Adapt [status] to the JVM backend selector. */
    fun capabilities(status: NativeStatus): RuntimeCapabilities {
        return RuntimeCapabilities(
            hexagonLibraryPresent = status.hexagon,
            openClLibraryPresent = status.openCl,
            llamaLinked = status.llamaLinked,
        )
    }

    /** Native GGUF check. `1` when the library is missing or the path is empty. */
    fun validateGguf(path: String): Int {
        if (!libraryLoaded) return 1
        return nativeValidateGguf(path)
    }

    /** Point the engine at the weights and the projector. A path change unloads the model. */
    fun setModels(gguf: String, mmproj: String) {
        if (libraryLoaded) nativeSetModels(gguf, mmproj)
    }

    /** Drop model paths so the next generate cannot use a removed file. */
    fun clearModels() {
        if (libraryLoaded) nativeSetModels("", "")
    }

    /** Clear both KV slots. Called on low memory and when a task is abandoned. */
    fun resetCache() {
        if (libraryLoaded) nativeResetCache()
    }

    /** Ask the sampler to stop. Lock-free. Safe to call while generate is running. */
    fun requestStop() {
        if (libraryLoaded) nativeRequestStop()
    }

    /** Clear the stop flag before a new command or a new listening session. */
    fun clearStop() {
        if (libraryLoaded) nativeClearStop()
    }

    /**
     * Run one greedy generation. Null when the library is missing.
     * Error strings start with `vox-error:` and are mapped by the runtime.
     */
    fun generateOrNull(
        system: String,
        user: String,
        systemHash: String,
        imageHash: String,
        rgb: ByteArray,
        width: Int,
        height: Int,
    ): String? {
        if (!libraryLoaded) return null
        return nativeGenerate(system, user, systemHash, imageHash, rgb, width, height)
    }

    private external fun nativeProbe(): IntArray
    private external fun nativeValidateGguf(path: String): Int
    private external fun nativeConfigure(threads: Int, context: Int, memoryMb: Int): Int
    private external fun nativeCacheResolve(systemHash: String, imageHash: String): IntArray
    private external fun nativeResetCache()
    private external fun nativeStatus(): Int
    private external fun nativeSetModels(gguf: String, mmproj: String)
    private external fun nativeRequestStop()
    private external fun nativeClearStop()
    private external fun nativeGenerate(
        system: String,
        user: String,
        systemHash: String,
        imageHash: String,
        rgb: ByteArray,
        width: Int,
        height: Int,
    ): String?

    companion object {
        private val libraryLoaded: Boolean = try {
            System.loadLibrary("voxruntime")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }
}
