package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.SolveEstimatedRewardMission;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Composes healing with mission selection based on saved difficulty estimates.
 */
public final class EstimatedRewardWithHealingProfile {

    public static final String KEY = "estimated-reward-with-healing-v1";

    private EstimatedRewardWithHealingProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(KEY, List.of(
                new HealAtOneLife(),
                new SolveEstimatedRewardMission(random))
        );
    }
}
