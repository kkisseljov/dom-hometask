package dev.mugloar.backend.automation.decision;

import java.util.Optional;

/**
 * Proposes a gameplay command without dispatching upstream or updating run progress.
 */
@FunctionalInterface
public interface DecisionRule {

    /**
     * Returns a decision when the rule can act in the supplied context.
     */
    Optional<Decision> propose(DecisionContext context);
}
