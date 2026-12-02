package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureBoard;
import dev.mugloar.backend.automation.decision.AutoPlayAction.SolveMission;
import dev.mugloar.backend.automation.reporting.AutoPlayActionOutcome;
import dev.mugloar.backend.automation.reporting.AutoPlayLineFormatter;
import dev.mugloar.backend.automation.reporting.RunnerActionEvent;
import dev.mugloar.backend.automation.reporting.RunnerEvent;
import dev.mugloar.backend.automation.reporting.RunnerEventKind;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameStats;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AutoPlayLineFormatterTest {

    @Test
    void showsTheSelectionAndReasonBeforeStatsWithRoundedReputation() {
        UUID sessionId = UUID.randomUUID();
        var stats = new GameStats(2, 78, 0, 928, 928, 55);
        var observation = new ReputationObservation(
                UUID.randomUUID(),
                sessionId,
                12,
                Instant.EPOCH,
                5,
                new BigDecimal("1.3000000000000003"),
                BigDecimal.valueOf(-2),
                BigDecimal.ZERO
        );
        var formatter = new AutoPlayLineFormatter();
        var solve = new RunnerEvent.Decision(
                sessionId,
                new SolveMission(UUID.randomUUID(), "ad-1"),
                "Selected mission",
                stats,
                observation,
                new RunnerEvent.BoardAdPreview("ad-1", 66, new BigDecimal("0.62962962962962962963"), "Help")
        );
        var buy = new RunnerEvent.Decision(
                sessionId,
                new BuyItem(UUID.randomUUID(), "hpot"),
                "Affordable healing potion",
                stats,
                observation,
                null
        );
        String state = " | turn=55 lives=2 gold=78 score=928 reputation=[people=1.3 state=-2 underworld=0]";

        assertThat(formatter.format(solve))
                .isEqualTo("DECISION SOLVE ad=\"ad-1\" R=66 E=0.63 reason=\"Selected mission\"" + state);
        assertThat(formatter.format(buy))
                .isEqualTo("DECISION BUY item=\"hpot\" reason=\"Affordable healing potion\"" + state);
        assertThat(observation.getPeople()).isEqualTo(new BigDecimal("1.3000000000000003"));
    }

    @Test
    void rendersCompactBoardWithRoundedEstimatesAndUnicodeSafePreview() {
        var payload = new RunnerActionEvent(
                UUID.randomUUID(),
                "test-profile",
                RunnerEventKind.CAPTURE_BOARD,
                "A current board is needed",
                AutoPlayActionOutcome.COMPLETED,
                null,
                null,
                null,
                null
        );
        String dragon = "\uD83D\uDC09";
        var ads = List.of(
                new RunnerEvent.BoardAdPreview("first", 66, new BigDecimal("0.62962962962962962963"),
                        "123456" + dragon + "7890"),
                new RunnerEvent.BoardAdPreview("second", 21, null, "Help\nnow")
        );

        String line = new AutoPlayLineFormatter().format(new RunnerEvent.Result(payload, new CaptureBoard(), ads));

        assertThat(line).isEqualTo("RESULT CAPTURE_BOARD COMPLETED "
                + "ads=[ID=\"first\", M=\"123456" + dragon + "...\", R=66, E=0.63"
                + " | ID=\"second\", M=\"Help now\", R=21, E=unknown]");
    }
}
