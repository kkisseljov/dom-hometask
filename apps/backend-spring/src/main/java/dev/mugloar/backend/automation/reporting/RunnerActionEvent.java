package dev.mugloar.backend.automation.reporting;

import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameStats;

import java.util.UUID;

/**
 * Reports a runner lifecycle step or gameplay result with the last confirmed game state.
 */
public record RunnerActionEvent(
        UUID sessionId,
        String profile,
        RunnerEventKind action,
        String reason,
        AutoPlayActionOutcome outcome,
        GameStats stats,
        ReputationObservation latestReputation,
        UUID attemptId,
        String error
) {
}
