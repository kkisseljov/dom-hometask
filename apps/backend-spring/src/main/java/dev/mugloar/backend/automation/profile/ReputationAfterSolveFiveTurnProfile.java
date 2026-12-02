package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.InvestigateReputationAfterSolve;
import dev.mugloar.backend.automation.rules.SolveEstimatedRewardMission;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Composes interval sampling with healing and estimated-reward missions.
 */
public final class ReputationAfterSolveFiveTurnProfile {

    public static final String KEY = "reputation-after-solve-5-turn-min-v1";

    private ReputationAfterSolveFiveTurnProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(KEY, List.of(
                new InvestigateReputationAfterSolve(5),
                new HealAtOneLife(),
                new SolveEstimatedRewardMission(random)
        ));
    }
}
