package com.voxai.local.core.device

/** Coarse RAM bucket. A 16 GB phone reports under 16 GiB of userspace-visible RAM. */
enum class RamTier {
    GB_12,
    GB_16,
}

/**
 * Threads, context length, and cache slots for one device.
 *
 * [preferHexagon] is recorded for callers and is not read by the native loader.
 * The linked binary's probe flags choose OpenCL or CPU.
 */
data class ResourcePlan(
    val tier: RamTier,
    val threads: Int,
    val contextTokens: Int,
    val maxMemoryMb: Int,
    val cacheSlots: Int,
    val preferHexagon: Boolean,
)

/** Maps total RAM bytes to a [ResourcePlan]. Both plans keep two cache slots. */
object ResourcePlanner {
    private const val GIB = 1024L * 1024L * 1024L

    /** 16 GB phones report a little under 16 GiB of userspace-visible RAM. */
    const val SIXTEEN_GB_THRESHOLD: Long = 14L * GIB

    /**
     * At or above [SIXTEEN_GB_THRESHOLD] (14 GiB): 6 threads, context 4096, 5120 MB.
     * Below that: 4 threads, context 3072, 3584 MB.
     */
    fun plan(totalRamBytes: Long): ResourcePlan {
        return if (totalRamBytes >= SIXTEEN_GB_THRESHOLD) {
            ResourcePlan(
                tier = RamTier.GB_16,
                threads = 6,
                contextTokens = 4096,
                maxMemoryMb = 5120,
                cacheSlots = 2,
                preferHexagon = true,
            )
        } else {
            ResourcePlan(
                tier = RamTier.GB_12,
                threads = 4,
                contextTokens = 3072,
                maxMemoryMb = 3584,
                cacheSlots = 2,
                preferHexagon = true,
            )
        }
    }
}
