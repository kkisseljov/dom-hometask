package dev.mugloar.backend.automation;

import dev.mugloar.backend.game.session.GameStats;

import java.util.UUID;

/**
 * Final report with the stop reason, last confirmed stats, and first observed target turn when available.
 */
record RunnerSummary(
        UUID sessionId,
        String profile,
        RunStopReason stopReason,
        GameStats stats,
        Integer firstTargetTurn
) {
    /**
     * Returns whether play ended normally, independently of the final score.
     */
    boolean completedNormally() {
        return stopReason == RunStopReason.NO_LIVES || stopReason == RunStopReason.NO_ELIGIBLE_MISSION;
    }
}
