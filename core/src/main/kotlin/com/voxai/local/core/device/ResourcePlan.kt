package com.voxai.local.core.device

enum class RamTier {
    GB_12,
    GB_16,
}

data class ResourcePlan(
    val tier: RamTier,
    val threads: Int,
    val contextTokens: Int,
    val maxMemoryMb: Int,
    val cacheSlots: Int,
    val preferHexagon: Boolean,
)

object ResourcePlanner {
    private const val GIB = 1024L * 1024L * 1024L

    /** 16 GB phones report a little under 16 GiB of userspace-visible RAM. */
    const val SIXTEEN_GB_THRESHOLD: Long = 14L * GIB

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
