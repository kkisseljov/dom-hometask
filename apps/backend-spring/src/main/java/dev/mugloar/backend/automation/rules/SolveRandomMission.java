package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.game.board.BoardAd;

import java.util.Optional;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.*;

/** Proposes a board capture or a random eligible unencoded mission. */
public record SolveRandomMission(RandomGenerator random) implements DecisionRule {

    private static final int PRIORITY = 10;

    /** Requests a board when it is unknown. A known board with no eligible mission yields no proposal. */
    @Override
    public Optional<Decision> propose(DecisionContext context) {
        var board = context.board();
        if (board == null) {
            return Optional.of(new Decision(new CaptureBoard(), PRIORITY, "A current board is needed"));
        }

        var eligible = board.messages().stream().filter(SolveRandomMission::isUnencoded).toList();
        if (eligible.isEmpty()) {
            return Optional.empty();
        }
        BoardAd ad = eligible.get(random.nextInt(eligible.size()));
        return Optional.of(new Decision(
                new SolveMission(board.snapshotId(), ad.getAdId()),
                PRIORITY,
                "Eligible unencoded mission"
        ));
    }

    /** Accepts only absent or null encoding markers for the baseline profile. */
    private static boolean isUnencoded(BoardAd ad) {
        // The upstream has sent numeric markers. Treat any non-null marker as unsupported.
        return ad.getExtraFields() == null || ad.getExtraFields().get("encrypted") == null;
    }
}
