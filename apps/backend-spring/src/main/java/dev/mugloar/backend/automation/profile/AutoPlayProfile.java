package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;

import java.util.List;
import java.util.Optional;

/**
 * A versioned strategy with an ordered list of decision rules.
 */
public record AutoPlayProfile(String key, List<DecisionRule> rules) {

    /**
     * Copies the rule list to preserve its order for the run.
     */
    public AutoPlayProfile {
        rules = List.copyOf(rules);
    }

    /**
     * Evaluates all rules against the same context. The highest priority wins, with ties going
     * to the earlier rule. An empty result means that no rule proposed an action.
     */
    public Optional<Decision> decide(DecisionContext context) {
        Decision best = null;

        for (DecisionRule rule : rules) {
            var decision = rule.propose(context);

            if (decision.isPresent() && (best == null || decision.get().priority() > best.priority())) {
                best = decision.get();
            }
        }

        return Optional.ofNullable(best);
    }
}
