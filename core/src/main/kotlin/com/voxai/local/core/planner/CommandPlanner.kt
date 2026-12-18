package com.voxai.local.core.planner

import com.voxai.local.core.router.CommandRouter
import com.voxai.local.core.router.Route
import com.voxai.local.core.safety.ActionRisk
import com.voxai.local.core.safety.KillSwitch
import com.voxai.local.core.safety.SafetyGuard

/** Utterance plus whether a five-second countdown is already armed. */
data class PlannerInput(
    val utterance: String,
    val confirmationArmed: Boolean,
)

/**
 * What the runtime should do with one utterance.
 *
 * [Abort] stops the session. [ConfirmNow] runs the armed action immediately.
 * [Reject] is spoken and not executed. [Run] is ready for the matching layer.
 */
sealed class Plan {
    data object Abort : Plan()
    data object ConfirmNow : Plan()
    data class Reject(val message: String) : Plan()
    data class Run(
        val route: Route,
        val risk: ActionRisk,
        val cancelledPending: Boolean = false,
    ) : Plan()
}

/**
 * Single entry for spoken and typed text.
 *
 * Stop and cancel abort before routing. "Go" during a countdown commits it.
 * Any other utterance while armed cancels the pending action and is planned fresh.
 * Utterances longer than [MAX_UTTERANCE] are rejected.
 */
class CommandPlanner(
    private val router: CommandRouter = CommandRouter(),
    private val safety: SafetyGuard = SafetyGuard(),
) {
    /** Route, then apply [SafetyGuard]. A [ActionRisk.BLOCK] command becomes [Plan.Reject]. */
    fun plan(input: PlannerInput): Plan {
        if (input.utterance.length > MAX_UTTERANCE) {
            return Plan.Reject("That was too long to run safely.")
        }
        if (KillSwitch.isAbort(input.utterance)) return Plan.Abort
        if (input.confirmationArmed) {
            if (KillSwitch.isGo(input.utterance)) return Plan.ConfirmNow
            return when (val fresh = decide(input.utterance)) {
                is Plan.Run -> fresh.copy(cancelledPending = true)
                else -> fresh
            }
        }
        return decide(input.utterance)
    }

    private fun decide(utterance: String): Plan {
        val route = router.route(utterance)
        val risk = safety.assessCommand(route.command)
        if (risk == ActionRisk.BLOCK) return Plan.Reject(safety.refusalMessage())
        return Plan.Run(route, risk)
    }

    companion object {
        const val MAX_UTTERANCE = 500
    }
}
