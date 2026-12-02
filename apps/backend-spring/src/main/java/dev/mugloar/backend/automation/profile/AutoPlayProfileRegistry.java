package dev.mugloar.backend.automation.profile;

import java.util.List;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * Registers the versioned profiles available to automated play launchers.
 */
public final class AutoPlayProfileRegistry {

    private static final List<ProfileEntry> PROFILES = List.of(
            new ProfileEntry(RandomWithShopProfile.KEY, RandomWithShopProfile::create),
            new ProfileEntry(RandomWithHealingProfile.KEY, RandomWithHealingProfile::create),
            new ProfileEntry(EstimatedRewardWithHealingProfile.KEY, EstimatedRewardWithHealingProfile::create),
            new ProfileEntry(LeastSampledWithHealingProfile.KEY, LeastSampledWithHealingProfile::create),
            new ProfileEntry(Rot13ProbeWithHealingProfile.KEY, Rot13ProbeWithHealingProfile::create),
            new ProfileEntry(ReputationAfterSolveProfile.KEY, ReputationAfterSolveProfile::create),
            new ProfileEntry(ReputationAfterSolveFiveTurnProfile.KEY, ReputationAfterSolveFiveTurnProfile::create),
            new ProfileEntry(EstimatedRewardWithUpgradesProfile.KEY, EstimatedRewardWithUpgradesProfile::create)
    );

    private AutoPlayProfileRegistry() {
    }

    /**
     * Returns the available profile keys in registration order.
     */
    public static List<String> keys() {
        return PROFILES.stream().map(ProfileEntry::key).toList();
    }

    /**
     * Creates the selected profile and its rules for one run.
     */
    public static AutoPlayProfile create(String key, RandomGenerator random) {
        return PROFILES.stream()
                .filter(profile -> profile.key().equals(key))
                .findFirst()
                .map(profile -> profile.factory().apply(random))
                .orElseThrow(() -> new IllegalArgumentException(
                        "Unknown autoplay profile '%s'. Available profiles: %s.".formatted(
                                key,
                                String.join(", ", keys())
                        )
                ));
    }

    private record ProfileEntry(String key, Function<RandomGenerator, AutoPlayProfile> factory) {
    }
}
