package dev.mugloar.backend.automation;

import dev.mugloar.backend.analytics.difficulty.MissionDifficulty;
import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionContext.ConfirmedPurchase;
import dev.mugloar.backend.automation.decision.DecisionContext.ShopCapture;
import dev.mugloar.backend.automation.reporting.RunnerEvent;
import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopResponse;
import lombok.Getter;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Holds the mutable, confirmed state of one automated run and builds its decision views.
 */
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

    @Getter
    private ReputationObservation latestReputation;
    private boolean reputationMeasurementPending;

    /**
     * Records the committed session and its initial stats.
     */
    void confirmStart(GameSession session) {
        sessionId = session.getId();
        applyStats(session.getStats());
    }

    /**
     * Freezes the saved catalog for subsequent decisions in this run.
     */
    void loadMissionDifficulties(List<MissionDifficulty> savedDifficulties) {
        missionDifficulties = List.copyOf(savedDifficulties);
    }

    /**
     * Stores the selected board snapshot, including a known empty board.
     */
    void confirmBoardCapture(NoticeBoard captured) {
        board = captured;
    }

    /**
     * Projects the newly captured board using the catalog already loaded for this run.
     */
    List<RunnerEvent.BoardAdPreview> capturedBoardPreview() {
        return board.messages().stream()
                .map(this::preview)
                .toList();
    }

    /**
     * Looks up the chosen ad in the exact captured snapshot for decision reporting.
     */
    RunnerEvent.BoardAdPreview selectedAdPreview(AutoPlayAction action) {
        if (!(action instanceof AutoPlayAction.SolveMission solve)
                || board == null
                || !board.snapshotId().equals(solve.snapshotId())
        ) {
            return null;
        }

        return board.messages().stream()
                .filter(ad -> ad.getAdId().equals(solve.adId()))
                .findFirst()
                .map(this::preview)
                .orElse(null);
    }

    private RunnerEvent.BoardAdPreview preview(BoardAd ad) {
        return new RunnerEvent.BoardAdPreview(
                ad.getAdId(),
                ad.getReward(),
                savedEstimate(ad),
                ad.getMessage()
        );
    }

    private BigDecimal savedEstimate(BoardAd ad) {
        if (!hasReadableDifficulty(ad)) {
            return null;
        }

        return missionDifficulties.stream()
                .filter(difficulty -> difficulty.label().equals(ad.getDifficultyLabel()))
                .findFirst()
                .map(MissionDifficulty::estimatedProbability)
                .orElse(null);
    }

    private static boolean hasReadableDifficulty(BoardAd ad) {
        var extraFields = ad.getExtraFields();
        return ad.isEncodingNormalized() || extraFields == null || extraFields.get("encrypted") == null;
    }

    /**
     * Stores the shop snapshot with the confirmed turn at capture.
     */
    void confirmShopCapture(ShopResponse captured) {
        shop = new ShopCapture(captured, stats.getTurn());
    }

    /**
     * Applies committed Solve stats and synchronizes the cached selections.
     */
    void confirmSolve(GameSession session, boolean success) {
        applyMutation(session);

        if (success) {
            reputationMeasurementPending = true;
        }
    }

    /**
     * Records the observation without replacing confirmed stats or selections.
     */
    void confirmReputation(ReputationObservation observation) {
        latestReputation = observation;
        reputationMeasurementPending = false;
    }

    /**
     * Applies the committed Buy result and records the turn before dispatch for the purchase interval.
     */
    void confirmBuy(GameSession session, int dispatchTurn, ConfirmedPurchase purchase) {
        boolean sameLives = stats.getLives().equals(session.getStats().getLives());
        applyMutation(session);
        lastBuyDispatchTurn = dispatchTurn;

        if (sameLives) {
            lastPurchaseAtCurrentLives = purchase;
        }
    }

    /**
     * Builds the view shared by all rules during the next arbitration pass.
     */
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

    /**
     * Applies confirmed stats and drops cached snapshots whose IDs are no longer selected.
     */
    private void applyMutation(GameSession session) {
        applyStats(session.getStats());

        if (board != null && !board.snapshotId().equals(session.getCurrentBoardId())) {
            board = null;
        }

        if (shop != null && !shop.response().shopSnapshotId().equals(session.getCurrentShopId())) {
            shop = null;
        }
    }

    /**
     * Replaces confirmed stats and records the first observed turn at or above the score target.
     */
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
