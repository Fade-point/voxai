package com.voxai.local.core.safety

/**
 * Stops a vision task that runs too long or repeats itself.
 *
 * The defaults are 8 steps and 3 identical signatures. [record] does not append
 * a signature that already trips a cap, so the failing action is not stored.
 */
class LoopDetector(
    private val maxSteps: Int = 8,
    private val maxRepeats: Int = 3,
) {
    private val history = ArrayDeque<String>()

    /** Result of [record]. [CONTINUE] is the only value that should execute the action. */
    enum class Decision {
        CONTINUE,
        MAX_STEPS,
        LOOP,
    }

    /** Drop history at the start of a new user command. */
    fun reset() {
        history.clear()
    }

    /**
     * Count [signature]. A third copy returns [Decision.LOOP]. An attempt past
     * [maxSteps] returns [Decision.MAX_STEPS]. Otherwise the signature is kept.
     */
    fun record(signature: String): Decision {
        if (history.count { it == signature } + 1 >= maxRepeats) return Decision.LOOP
        if (history.size >= maxSteps) return Decision.MAX_STEPS
        history.addLast(signature)
        return Decision.CONTINUE
    }

    /** How many signatures have been accepted so far. */
    fun size(): Int = history.size
}
