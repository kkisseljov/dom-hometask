package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.BuyUpgrades;
import dev.mugloar.backend.automation.rules.BuyUpgrades.UpgradeTier;
import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.SolveEstimatedRewardMission;

import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Combines expected-reward mission selection with healing and equipment upgrades.
 */
public final class EstimatedRewardWithUpgradesProfile {

    public static final String KEY = "estimated-reward-with-upgrades-v6";

    private EstimatedRewardWithUpgradesProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        var upgradeTiers = List.of(
                new UpgradeTier(1_200, Set.of("ch", "iron")),
                new UpgradeTier(400, Set.of("cs", "wax"))
        );

        return new AutoPlayProfile(KEY, List.of(
                new HealAtOneLife(),
                new BuyUpgrades(15, 5, upgradeTiers, random),
                new SolveEstimatedRewardMission(random)
        ));
    }
}
