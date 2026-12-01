package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.SolveRandomMission;

import java.util.List;
import java.util.random.RandomGenerator;

/** Assembles the versioned healing and random mission strategy used by the CLI. */
public final class RandomWithHealingProfile {

    public static final String KEY = "random-with-healing-v1";

    private RandomWithHealingProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(KEY, List.of(new HealAtOneLife(), new SolveRandomMission(random)));
    }
}
