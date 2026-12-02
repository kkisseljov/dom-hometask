package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.game.board.BoardAd;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/**
 * Selects an eligible mission by the fewest attempts in the run's saved catalog.
 */
public record SolveLeastSampledMission(RandomGenerator random) implements DecisionRule {

    // Unicode White_Space matches the catalog's blank check, including nonbreaking spaces.
    private static final Pattern NON_WHITESPACE = Pattern.compile("\\S", Pattern.UNICODE_CHARACTER_CLASS);

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        return MissionProposal.propose(
                context,
                eligible -> select(eligible, context),
                "Eligible unencoded mission ranked by saved attempt count when labeled"
        );
    }

    /**
     * Ranks ads with nonblank labels by their saved total of successes, failures, and unknown outcomes.
     * A nonblank label absent from the catalog has zero attempts. Choose randomly among equal minima
     * or among all eligible ads when none has a nonblank label.
     */
    private BoardAd select(List<BoardAd> eligible, DecisionContext context) {
        var counts = new HashMap<String, Long>();
        for (var difficulty : context.missionDifficulties()) {
            long total = difficulty.successCount() + difficulty.failureCount() + difficulty.unknownCount();
            counts.put(difficulty.label(), total);
        }

        long minimum = Long.MAX_VALUE;
        var leastSampled = new ArrayList<BoardAd>();
        for (BoardAd ad : eligible) {
            String label = ad.getDifficultyLabel();
            if (label == null || !NON_WHITESPACE.matcher(label).find()) {
                continue;
            }

            long count = counts.getOrDefault(label, 0L);
            if (count < minimum) {
                minimum = count;
                leastSampled.clear();
            }

            if (count == minimum) {
                leastSampled.add(ad);
            }
        }

        List<BoardAd> candidates = leastSampled.isEmpty() ? eligible : leastSampled;
        return candidates.get(random.nextInt(candidates.size()));
    }
}
