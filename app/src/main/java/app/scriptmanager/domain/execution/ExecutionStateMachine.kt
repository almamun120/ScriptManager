package app.scriptmanager.domain.execution

import app.scriptmanager.domain.model.ExecutionState
import app.scriptmanager.domain.model.ExecutionState.COMPLETED
import app.scriptmanager.domain.model.ExecutionState.FAILED
import app.scriptmanager.domain.model.ExecutionState.IDLE
import app.scriptmanager.domain.model.ExecutionState.PAUSED
import app.scriptmanager.domain.model.ExecutionState.RUNNING
import app.scriptmanager.domain.model.ExecutionState.STARTING
import app.scriptmanager.domain.model.ExecutionState.STOPPED
import app.scriptmanager.domain.model.ExecutionState.STOPPING

/**
 * The only place that decides which state changes are valid.
 *
 *   IDLE/COMPLETED/FAILED/STOPPED --PLAY--> STARTING --> RUNNING <--PUSH--> PAUSED
 *   STARTING/RUNNING/PAUSED --END--> STOPPING --> STOPPED
 *   RUNNING --exit 0--> COMPLETED,  RUNNING/PAUSED --exit != 0--> FAILED
 *
 * STOPPING is also used while results are being copied after a normal exit.
 */
object ExecutionStateMachine {

    private val allowed: Map<ExecutionState, Set<ExecutionState>> = mapOf(
        IDLE to setOf(STARTING),
        STARTING to setOf(RUNNING, FAILED, STOPPING, STOPPED),
        RUNNING to setOf(PAUSED, STOPPING, COMPLETED, FAILED),
        PAUSED to setOf(RUNNING, STOPPING, FAILED),
        STOPPING to setOf(STOPPED, COMPLETED, FAILED),
        COMPLETED to setOf(STARTING),
        FAILED to setOf(STARTING),
        STOPPED to setOf(STARTING)
    )

    fun canTransition(from: ExecutionState, to: ExecutionState): Boolean = to in allowed[from].orEmpty()

    /** PLAY starts a new run; it is refused while a run is active (no duplicate processes). */
    fun canPlay(state: ExecutionState): Boolean = canTransition(state, STARTING)

    /** PUSH only toggles between RUNNING and PAUSED. */
    fun canPush(state: ExecutionState): Boolean = state == RUNNING || state == PAUSED

    /** END works while a process is active and not already being stopped. */
    fun canEnd(state: ExecutionState): Boolean = state == STARTING || state == RUNNING || state == PAUSED

    fun isTerminal(state: ExecutionState): Boolean = state == COMPLETED || state == FAILED || state == STOPPED

    /** State after the process has exited on its own or after it was ended. */
    fun finalState(stopRequested: Boolean, exitCode: Int): ExecutionState = when {
        stopRequested -> STOPPED
        exitCode == 0 -> COMPLETED
        else -> FAILED
    }
}
