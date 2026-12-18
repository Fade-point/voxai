package com.voxai.local.core.safety

class LoopDetector(
    private val maxSteps: Int = 8,
    private val maxRepeats: Int = 3,
) {
    private val history = ArrayDeque<String>()

    enum class Decision {
        CONTINUE,
        MAX_STEPS,
        LOOP,
    }

    fun reset() {
        history.clear()
    }

    fun record(signature: String): Decision {
        if (history.count { it == signature } + 1 >= maxRepeats) return Decision.LOOP
        if (history.size >= maxSteps) return Decision.MAX_STEPS
        history.addLast(signature)
        return Decision.CONTINUE
    }

    fun size(): Int = history.size
}
