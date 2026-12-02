package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.game.board.BoardAd;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;

/**
 * Selects an eligible mission by expected reward using the run's saved estimates.
 */
public record SolveEstimatedRewardMission(RandomGenerator random) implements DecisionRule {

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        return MissionProposal.propose(
                context,
                eligible -> select(eligible, context),
                "Eligible unencoded mission ranked by estimated reward when available"
        );
    }

    /**
     * Ranks ads by saved probability times advertised reward, looking up each estimate by exact label.
     * A measured zero participates in ranking. If several ads share the maximum score, select randomly
     * among them. If every estimate is missing, select randomly from all eligible ads.
     */
    private BoardAd select(List<BoardAd> eligible, DecisionContext context) {
        var probabilities = new HashMap<String, BigDecimal>();
        for (var difficulty : context.missionDifficulties()) {
            probabilities.put(difficulty.label(), difficulty.estimatedProbability());
        }

        BigDecimal highestScore = null;
        var best = new ArrayList<BoardAd>();
        for (BoardAd ad : eligible) {
            BigDecimal probability = probabilities.get(ad.getDifficultyLabel());
            if (probability == null) {
                continue;
            }

            BigDecimal score = probability.multiply(BigDecimal.valueOf(ad.getReward()));

            int comparison = highestScore == null
                    ? 1
                    : score.compareTo(highestScore);

            if (comparison > 0) {
                highestScore = score;
                best.clear();
            }

            if (comparison >= 0) {
                best.add(ad);
            }
        }

        List<BoardAd> candidates = best.isEmpty() ? eligible : best;
        return candidates.get(random.nextInt(candidates.size()));
    }
}
