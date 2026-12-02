package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionContext.ConfirmedPurchase;
import dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome;
import dev.mugloar.backend.automation.reporting.RunnerEventKind;
import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.board.BoardService;
import dev.mugloar.backend.game.purchase.PurchaseService;
import dev.mugloar.backend.game.reputation.ReputationService;
import dev.mugloar.backend.game.shop.ShopService;
import dev.mugloar.backend.game.solve.SolveService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.function.Supplier;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.*;

/**
 * Dispatches typed commands through gameplay services and applies confirmed results.
 */
@Service
@Slf4j
@RequiredArgsConstructor
class AutoPlayActionExecutor {

    private final BoardService boards;
    private final ShopService shops;
    private final SolveService solves;
    private final PurchaseService purchases;
    private final ReputationService reputation;

    /**
     * Executes a winning command using the pre-dispatch turn to record a confirmed Buy.
     */
    AutoPlayActionResult executeAction(AutoPlayAction action, AutoPlayRunState state, DecisionContext beforeDispatch) {
        UUID sessionId = state.getSessionId();

        return executeWorkflow(RunnerEventKind.forAction(action), sessionId, () -> switch (action) {

            case CaptureBoard ignored -> {
                state.confirmBoardCapture(boards.captureBoard(sessionId));
                yield new AutoPlayActionResult(AutoPlayActionOutcome.COMPLETED, null, null);
            }

            case CaptureShop ignored -> {
                state.confirmShopCapture(shops.captureShop(sessionId));
                yield new AutoPlayActionResult(AutoPlayActionOutcome.COMPLETED, null, null);
            }

            case BuyItem buy -> {
                var result = purchases.buy(sessionId, buy.snapshotId(), buy.itemId());
                var purchase = new ConfirmedPurchase(buy.itemId(), result.shoppingSuccess());
                state.confirmBuy(result.session(), beforeDispatch.stats().getTurn(), purchase);

                var outcome = result.shoppingSuccess()
                        ? AutoPlayActionOutcome.COMPLETED
                        : AutoPlayActionOutcome.REJECTED;

                yield new AutoPlayActionResult(outcome, result.attemptId(), null);
            }

            case SolveMission solve -> {
                var result = solves.solve(sessionId, solve.snapshotId(), solve.adId());
                var attempt = result.attempt();
                state.confirmSolve(result.session(), attempt.getSuccess());

                var outcome = attempt.getSuccess()
                        ? AutoPlayActionOutcome.COMPLETED
                        : AutoPlayActionOutcome.REJECTED;

                yield new AutoPlayActionResult(outcome, attempt.getId(), null);
            }
            case InvestigateReputation ignored -> {
                state.confirmReputation(reputation.investigateReputation(sessionId));
                yield new AutoPlayActionResult(AutoPlayActionOutcome.COMPLETED, null, null);
            }
        });
    }

    /**
     * Translates failures from Start and gameplay. A recorded attempt ID identifies an unknown outcome.
     */
    static AutoPlayActionResult executeWorkflow(
            RunnerEventKind kind,
            UUID sessionId,
            Supplier<AutoPlayActionResult> workflow
    ) {
        try {
            return workflow.get();

        } catch (GameOperationException failure) {
            var outcome = failure.attemptId() == null
                    ? AutoPlayActionOutcome.FAILED
                    : AutoPlayActionOutcome.UNKNOWN;

            return new AutoPlayActionResult(outcome, failure.attemptId(), failure.code().name());

        } catch (RuntimeException failure) {
            // A failed commit cannot confirm new stats. Report the failure and stop dispatching.
            log.error("Unexpected failure during {} for session {}", kind, sessionId, failure);

            return new AutoPlayActionResult(
                    AutoPlayActionOutcome.FAILED,
                    null,
                    failure.getClass().getSimpleName()
            );
        }
    }
}
