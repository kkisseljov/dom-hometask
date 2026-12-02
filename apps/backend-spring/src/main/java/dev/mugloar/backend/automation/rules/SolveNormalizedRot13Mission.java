package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.AutoPlayAction.SolveMission;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.game.board.BoardAd;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Proposes the first normalized ROT13 ad on the current board.
 */
public final class SolveNormalizedRot13Mission implements DecisionRule {

    private static final int PRIORITY = 15;
    private static final BigDecimal ROT13_MARKER = BigDecimal.valueOf(2);

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        var board = context.board();
        if (board == null) {
            return Optional.empty();
        }

        return board.messages().stream()
                .filter(SolveNormalizedRot13Mission::isNormalizedRot13)
                .findFirst()
                .map(ad -> new Decision(
                        new SolveMission(board.snapshotId(), ad.getAdId()),
                        PRIORITY,
                        "Normalized ROT13 mission probe"
                ));
    }

    private static boolean isNormalizedRot13(BoardAd ad) {
        var fields = ad.getExtraFields();
        if (!ad.isEncodingNormalized() || fields == null) {
            return false;
        }

        // JSON numbers are finite. Preserve the stored precision and ignore decimal scale, as the decoder does.
        return fields.get("encrypted") instanceof Number marker
                && new BigDecimal(marker.toString()).compareTo(ROT13_MARKER) == 0;
    }
}
