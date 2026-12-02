package dev.mugloar.backend.automation.decision;

import java.util.UUID;

/**
 * An upstream gameplay command selected by a decision rule.
 */
public sealed interface AutoPlayAction {

    /**
     * Measures reputation for the running session.
     */
    record InvestigateReputation() implements AutoPlayAction {
    }

    /**
     * Captures the notice board for the running session.
     */
    record CaptureBoard() implements AutoPlayAction {
    }

    /**
     * Captures shop offers for the running session.
     */
    record CaptureShop() implements AutoPlayAction {
    }

    /**
     * Identifies an ad in the exact board snapshot selected by the rule.
     */
    record SolveMission(UUID snapshotId, String adId) implements AutoPlayAction {
    }

    /**
     * Identifies an item in the exact shop snapshot selected by the rule.
     */
    record BuyItem(UUID snapshotId, String itemId) implements AutoPlayAction {
    }

}
