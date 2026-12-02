package dev.mugloar.backend.automation.profile;

import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.automation.rules.SolveNormalizedRot13Mission;
import dev.mugloar.backend.automation.rules.SolveRandomMission;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Probes normalized ROT13 missions while retaining healing and random mission selection.
 */
public final class Rot13ProbeWithHealingProfile {

    public static final String KEY = "rot13-probe-with-healing-v1";

    private Rot13ProbeWithHealingProfile() {
    }

    public static AutoPlayProfile create(RandomGenerator random) {
        return new AutoPlayProfile(
                KEY,
                List.of(new HealAtOneLife(), new SolveNormalizedRot13Mission(), new SolveRandomMission(random))
        );
    }
}
