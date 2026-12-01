package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.AutoPlayAction.InvestigateReputation;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;

import java.util.Optional;

/**
 * Samples a pending measurement once the optional confirmed-turn interval has elapsed.
 */
public record InvestigateReputationAfterSolve(int minimumTurns) implements DecisionRule {

    private static final int PRIORITY = 30;

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        if (context.stats().getLives() <= 0 || !context.reputationMeasurementPending() || !intervalElapsed(context)) {
            return Optional.empty();
        }
        return Optional.of(new Decision(new InvestigateReputation(), PRIORITY, "Measure reputation after Solve"));
    }

    private boolean intervalElapsed(DecisionContext context) {
        if (minimumTurns == 0) {
            return true;
        }
        var previous = context.latestReputation();
        Integer previousTurn = previous == null
                ? Integer.valueOf(0)
                : previous.getLastKnownTurn();
        Integer currentTurn = context.stats().getTurn();
        return previousTurn != null && currentTurn != null && currentTurn >= (long) previousTurn + minimumTurns;
    }
}
