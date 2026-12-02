package dev.mugloar.backend.automation.reporting;

import dev.mugloar.backend.automation.decision.AutoPlayAction;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureBoard;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureShop;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.InvestigateReputation;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.SolveMission;

/**
 * Stable CLI event labels for lifecycle steps and gameplay actions.
 */
public enum RunnerEventKind {
    START,
    CAPTURE_BOARD,
    SOLVE,
    CAPTURE_SHOP,
    BUY,
    STOP,
    INVESTIGATE_REPUTATION;

    /**
     * Maps a typed gameplay command to its reporting label.
     */
    public static RunnerEventKind forAction(AutoPlayAction action) {
        return switch (action) {
            case CaptureBoard ignored -> CAPTURE_BOARD;
            case CaptureShop ignored -> CAPTURE_SHOP;
            case SolveMission ignored -> SOLVE;
            case BuyItem ignored -> BUY;
            case InvestigateReputation ignored -> INVESTIGATE_REPUTATION;
        };
    }
}
