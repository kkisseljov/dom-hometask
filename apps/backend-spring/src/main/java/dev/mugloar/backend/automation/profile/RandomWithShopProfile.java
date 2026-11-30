package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.BuyWithMinimumInterval;
import dev.mugloar.backend.automation.rules.SolveRandomMission;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Assembles the versioned random mission and purchase strategy used by the CLI.
 */
public final class RandomWithShopProfile {

    public static final String KEY = "random-with-shop-v2";

    private RandomWithShopProfile() {
    }

    /**
     * Creates the baseline rules with a random source for this run.
     */
    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(KEY, List.of(
                new BuyWithMinimumInterval(5, random),
                new SolveRandomMission(random))
        );
    }
}
