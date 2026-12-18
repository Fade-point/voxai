package com.voxai.local.core.safety

data class ConfirmState(
    val phase: Phase = Phase.IDLE,
    val actionLabel: String = "",
    val deadlineMs: Long = 0,
    val nowMs: Long = 0,
    val totalMs: Long = DEFAULT_MS,
) {
    val remainingMs: Long
        get() = if (phase == Phase.ARMED) (deadlineMs - nowMs).coerceAtLeast(0) else 0

    val elapsedFraction: Float
        get() = if (phase == Phase.ARMED && totalMs > 0) {
            ((totalMs - remainingMs).toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val banner: String
        get() = if (phase == Phase.ARMED) ConfirmationCopy.banner(actionLabel, remainingMs) else ""

    val canExecute: Boolean
        get() = phase == Phase.COMMITTED

    enum class Phase {
        IDLE,
        ARMED,
        COMMITTED,
        CANCELLED,
    }

    companion object {
        const val DEFAULT_MS = 5_000L
    }
}

object ConfirmationCopy {
    fun banner(action: String, remainingMs: Long): String {
        val seconds = ((remainingMs + 999) / 1000).toInt().coerceAtLeast(0)
        return "About to $action in $seconds... say stop to cancel · say go to go"
    }
}

class ConfirmationMachine {
    fun idle(): ConfirmState = ConfirmState()

    fun reduce(state: ConfirmState, event: Event): ConfirmState = when (event) {
        is Event.Arm -> ConfirmState(
            phase = ConfirmState.Phase.ARMED,
            actionLabel = event.action,
            deadlineMs = event.nowMs + event.totalMs,
            nowMs = event.nowMs,
            totalMs = event.totalMs,
        )
        is Event.Tick -> tick(state, event.nowMs)
        Event.Go -> if (state.phase == ConfirmState.Phase.ARMED) state.copy(phase = ConfirmState.Phase.COMMITTED) else state
        Event.Stop, Event.Touch, Event.StopButton ->
            if (state.phase == ConfirmState.Phase.ARMED) state.copy(phase = ConfirmState.Phase.CANCELLED) else state
    }

    private fun tick(state: ConfirmState, nowMs: Long): ConfirmState {
        if (state.phase != ConfirmState.Phase.ARMED) return state
        return if (nowMs >= state.deadlineMs) {
            state.copy(phase = ConfirmState.Phase.COMMITTED, nowMs = state.deadlineMs)
        } else {
            state.copy(nowMs = nowMs)
        }
    }

    sealed class Event {
        data class Arm(val action: String, val nowMs: Long, val totalMs: Long = ConfirmState.DEFAULT_MS) : Event()
        data class Tick(val nowMs: Long) : Event()
        data object Go : Event()
        data object Stop : Event()
        data object Touch : Event()
        data object StopButton : Event()
    }
}
