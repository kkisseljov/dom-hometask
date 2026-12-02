package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.game.board.BoardAd;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureBoard;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.SolveMission;

/**
 * Owns the current-board and eligibility requirements shared by mission rules.
 */
final class MissionProposal {

    private static final int PRIORITY = 10;

    private MissionProposal() {
    }

    /**
     * Requests a capture when no current board is available. Otherwise, invokes the selector only
     * when the current snapshot has eligible unencoded ads and includes that snapshot ID in the Solve.
     */
    static Optional<Decision> propose(
            DecisionContext context,
            Function<List<BoardAd>, BoardAd> select,
            String reason
    ) {
        var board = context.board();
        if (board == null) {
            return Optional.of(new Decision(
                    new CaptureBoard(), PRIORITY, "A current board is needed")
            );
        }

        var eligible = board.messages().stream().filter(MissionProposal::isUnencoded).toList();
        if (eligible.isEmpty()) {
            return Optional.empty();
        }

        BoardAd ad = select.apply(eligible);
        return Optional.of(new Decision(
                new SolveMission(board.snapshotId(), ad.getAdId()), PRIORITY, reason)
        );
    }

    private static boolean isUnencoded(BoardAd ad) {
        // The upstream has sent numeric markers. Treat any non-null marker as unsupported.
        return ad.getExtraFields() == null || ad.getExtraFields().get("encrypted") == null;
    }
}
