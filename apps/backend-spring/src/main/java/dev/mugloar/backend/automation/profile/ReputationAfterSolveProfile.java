package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.InvestigateReputationAfterSolve;
import dev.mugloar.backend.automation.rules.SolveEstimatedRewardMission;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Composes reputation sampling with healing and estimated-reward missions.
 */
public final class ReputationAfterSolveProfile {

    public static final String KEY = "reputation-after-solve-v1";

    private ReputationAfterSolveProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(KEY, List.of(
                new InvestigateReputationAfterSolve(0),
                new HealAtOneLife(),
                new SolveEstimatedRewardMission(random)
        ));
    }
}
