package dev.mugloar.backend.automation.reporting;

import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameStats;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Publishes a winning decision before dispatch and confirmed state after the workflow returns.
 */
public sealed interface RunnerEvent {

    record Decision(
            UUID sessionId,
            AutoPlayAction action,
            String reason,
            GameStats stats,
            ReputationObservation latestReputation,
            BoardAdPreview selectedAd
    ) implements RunnerEvent {
    }

    /**
     * Keeps display details separate from the legacy CLI JSON payload.
     */
    record Result(
            RunnerActionEvent payload,
            AutoPlayAction command,
            List<BoardAdPreview> capturedBoard
    ) implements RunnerEvent {
    }

    record BoardAdPreview(
            String adId,
            int reward,
            BigDecimal estimate,
            String message
    ) {
    }
}
