package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;

import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * Proposes a board capture or a random eligible unencoded mission.
 */
public record SolveRandomMission(RandomGenerator random) implements DecisionRule {

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        return MissionProposal.propose(
                context,
                eligible -> eligible.get(random.nextInt(eligible.size())),
                "Eligible unencoded mission"
        );
    }
}
