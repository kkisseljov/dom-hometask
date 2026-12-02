package dev.mugloar.backend.automation.decision;

import dev.mugloar.backend.analytics.difficulty.MissionDifficulty;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopResponse;

import java.util.List;

/**
 * The confirmed state, known snapshots, and run progress shared by all rules in one decision step.
 * A null board or shop means there is no current snapshot. A present snapshot may contain no offers or ads.
 * Rules share the difficulty estimates loaded at the beginning of the run.
 */
public record DecisionContext(
        GameStats stats,
        NoticeBoard board,
        ShopCapture shop,
        Integer lastBuyDispatchTurn,
        ReputationObservation latestReputation,
        ConfirmedPurchase lastPurchaseAtCurrentLives,
        List<MissionDifficulty> missionDifficulties,
        boolean reputationMeasurementPending
) {
    /**
     * Pairs a shop snapshot with the confirmed turn at capture.
     */
    public record ShopCapture(ShopResponse response, int turn) {}

    /**
     * The last observed Buy during this unchanged life count, if any.
     */
    public record ConfirmedPurchase(String itemId, boolean success) {}
}
