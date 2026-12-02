package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.SolveLeastSampledMission;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Composes healing with mission selection for collecting difficulty observations.
 */
public final class LeastSampledWithHealingProfile {

    public static final String KEY = "least-sampled-with-healing-v1";

    private LeastSampledWithHealingProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(KEY, List.of(new HealAtOneLife(), new SolveLeastSampledMission(random)));
    }
}
