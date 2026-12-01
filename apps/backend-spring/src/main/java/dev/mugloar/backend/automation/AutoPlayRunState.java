package dev.mugloar.backend.automation;

import dev.mugloar.backend.analytics.difficulty.MissionDifficulty;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionContext.ConfirmedPurchase;
import dev.mugloar.backend.automation.decision.DecisionContext.ShopCapture;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopResponse;
import lombok.Getter;

import java.util.List;
import java.util.UUID;

/** Holds the mutable, confirmed state of one automated run and builds its decision views. */
final class AutoPlayRunState {

    private List<MissionDifficulty> missionDifficulties = List.of();

    @Getter
    private UUID sessionId;
    @Getter
    private GameStats stats;
    @Getter
    private Integer firstTargetTurn;

    private NoticeBoard board;
    private ShopCapture shop;
    private Integer lastBuyDispatchTurn;
    // Keep a list of confirmed attempts if a profile needs to remember several purchases at the same life count.
    private ConfirmedPurchase lastPurchaseAtCurrentLives;
    private ReputationObservation latestReputation;
    private boolean reputationMeasurementPending;

    /** Records the committed session and its initial stats. */
    void confirmStart(GameSession session) {
        sessionId = session.getId();
        applyStats(session.getStats());
    }

    /** Freezes the saved catalog for subsequent decisions in this run. */
    void loadMissionDifficulties(List<MissionDifficulty> savedDifficulties) {
        missionDifficulties = List.copyOf(savedDifficulties);
    }

    /** Stores the selected board snapshot, including a known empty board. */
    void confirmBoardCapture(NoticeBoard captured) {
        board = captured;
    }

    /** Stores the shop snapshot with the confirmed turn at capture. */
    void confirmShopCapture(ShopResponse captured) {
        shop = new ShopCapture(captured, stats.getTurn());
    }

    /** Applies committed Solve stats and synchronizes the cached selections. */
    void confirmSolve(GameSession session, boolean success) {
        applyMutation(session);
        if (success) {
            reputationMeasurementPending = true;
        }
    }

    /** Records the observation without replacing confirmed stats or selections. */
    void confirmReputation(ReputationObservation observation) {
        latestReputation = observation;
        reputationMeasurementPending = false;
    }

    /** Applies the committed Buy result and records the turn before dispatch for the purchase interval. */
    void confirmBuy(GameSession session, int dispatchTurn, ConfirmedPurchase purchase) {
        boolean sameLives = stats.getLives().equals(session.getStats().getLives());
        applyMutation(session);
        lastBuyDispatchTurn = dispatchTurn;
        if (sameLives) {
            lastPurchaseAtCurrentLives = purchase;
        }
    }

    /** Builds the view shared by all rules during the next arbitration pass. */
    DecisionContext context() {
        return new DecisionContext(
                stats,
                board,
                shop,
                lastBuyDispatchTurn,
                latestReputation,
                lastPurchaseAtCurrentLives,
                missionDifficulties,
                reputationMeasurementPending
        );
    }

    /** Applies confirmed stats and drops cached snapshots whose IDs are no longer selected. */
    private void applyMutation(GameSession session) {
        applyStats(session.getStats());
        if (board != null && !board.snapshotId().equals(session.getCurrentBoardId())) {
            board = null;
        }
        if (shop != null && !shop.response().shopSnapshotId().equals(session.getCurrentShopId())) {
            shop = null;
        }
    }

    /** Replaces confirmed stats and records the first observed turn at or above the score target. */
    private void applyStats(GameStats confirmed) {
        if (stats != null && !stats.getLives().equals(confirmed.getLives())) {
            lastPurchaseAtCurrentLives = null;
        }
        stats = confirmed;
        if (firstTargetTurn == null && stats.getScore() >= 1_000) {
            firstTargetTurn = stats.getTurn();
        }
    }
}
