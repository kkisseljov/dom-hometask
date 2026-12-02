package dev.mugloar.backend.automation;

import dev.mugloar.backend.analytics.difficulty.MissionDifficulty;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.rules.SolveEstimatedRewardMission;
import dev.mugloar.backend.automation.rules.SolveLeastSampledMission;
import dev.mugloar.backend.automation.rules.SolveRandomMission;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;
import dev.mugloar.backend.game.session.GameStats;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.LAST_CHOICE;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.ad;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.board;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.choice;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureBoard;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.SolveMission;
import static org.assertj.core.api.Assertions.assertThat;

class MissionSelectionTest {

    @Test
    void selectsOnlyMissionsWithAnAbsentOrNullEncryptionMarker() {
        var nullMarker = new HashMap<String, Object>();
        nullMarker.put("encrypted", null);
        var encoded = ad("encoded", null, 15, Map.of("encrypted", 1));
        var ambiguous = ad("ambiguous", null, 15, Map.of("encrypted", "maybe"));
        var messages = List.of(
                ad("plain", null, 15),
                encoded,
                ad("null-marker", null, 15, nullMarker),
                ambiguous
        );

        var captured = board(messages);
        var context = missionContext(captured, List.of());
        var eligibleIds = List.of("plain", "null-marker");
        for (int index = 0; index < eligibleIds.size(); index++) {
            var rule = new SolveRandomMission(choice(index, eligibleIds.size()));
            assertThat(rule.propose(context).map(Decision::action))
                    .contains(new SolveMission(captured.snapshotId(), eligibleIds.get(index)));
        }

        // A captured board with no eligible ads produces no action.
        var rule = new SolveRandomMission(LAST_CHOICE);
        var ineligible = board(List.of(encoded, ambiguous));
        assertThat(rule.propose(missionContext(ineligible, List.of()))).isEmpty();
        assertThat(rule.propose(missionContext(board(List.of()), List.of()))).isEmpty();
    }

    @Test
    void ranksWithBothProbabilityAndReward() {
        var estimates = List.of(estimate("high", "1.0", 1, 0), estimate("low", "0.5", 1, 1));
        var higherProbabilityWins = board(List.of(ad("high", "high", 10), ad("low", "low", 18)));
        var higherRewardWins = board(List.of(ad("high", "high", 10), ad("low", "low", 22)));
        var rule = new SolveEstimatedRewardMission(LAST_CHOICE);

        assertThat(rule.propose(missionContext(higherProbabilityWins, estimates)).map(Decision::action))
                .contains(new SolveMission(higherProbabilityWins.snapshotId(), "high"));
        assertThat(rule.propose(missionContext(higherRewardWins, estimates)).map(Decision::action))
                .contains(new SolveMission(higherRewardWins.snapshotId(), "low"));
    }

    @Test
    void choosesOnlyAmongExactTiesAcrossScales() {
        var estimates = List.of(estimate("high", "1.00", 1, 0), estimate("low", "0.5", 1, 1));
        var encoded = ad("encoded", "high", 10, Map.of("encrypted", 1));
        var captured = board(List.of(
                ad("first", "high", 10),
                encoded,
                ad("last", "low", 20),
                ad("lower", "high", 9)
        ));

        var tiedIds = List.of("first", "last");
        for (int index = 0; index < tiedIds.size(); index++) {
            var rule = new SolveEstimatedRewardMission(choice(index, tiedIds.size()));
            assertThat(rule.propose(missionContext(captured, estimates)).map(Decision::action))
                    .contains(new SolveMission(captured.snapshotId(), tiedIds.get(index)));
        }
    }

    @Test
    void distinguishesMeasuredZeroFromMissingEstimatesAndFallsBackAcrossEligibleAds() {
        var rule = new SolveEstimatedRewardMission(LAST_CHOICE);
        var unavailable = estimate("unknown", null, 0, 0);
        var zero = estimate("Zero", "0", 0, 1);
        var captured = board(List.of(
                ad("zero", "Zero", 1),
                ad("missing-probability", "unknown", 100),
                ad("unmatched", "zero", 100),
                ad("no-label", null, 100)
        ));

        // An observed zero ranks ahead of all missing estimates.
        assertThat(rule.propose(missionContext(captured, List.of(unavailable, zero))).map(Decision::action))
                .contains(new SolveMission(captured.snapshotId(), "zero"));

        // With no matching estimate, the rule chooses from the eligible ads.
        var fallback = board(List.of(ad("unknown", "unknown", 100), ad("unmatched", "zero", 1)));
        assertThat(rule.propose(missionContext(fallback, List.of(unavailable, zero))).map(Decision::action))
                .contains(new SolveMission(fallback.snapshotId(), "unmatched"));
    }

    @Test
    void requestsCaptureForMissingBoardAndStopsForEmptyOrEncodedBoard() {
        var rule = new SolveEstimatedRewardMission(LAST_CHOICE);
        var encoded = ad("encoded", null, 15, Map.of("encrypted", 1));

        assertThat(rule.propose(missionContext(null, List.of())).map(Decision::action))
                .contains(new CaptureBoard());
        assertThat(rule.propose(missionContext(board(List.of()), List.of()))).isEmpty();
        assertThat(rule.propose(missionContext(board(List.of(encoded)), List.of()))).isEmpty();
    }

    @Test
    void ranksByAllSavedOutcomesAcrossConfirmedProgress() {
        var catalog = List.of(
                new MissionDifficulty("Popular", 1, 0, 2, BigDecimal.ONE, null),
                estimate("Rare", "0", 0, 2)
        );
        var captured = board(List.of(ad("rare", "Rare", 10), ad("popular", "Popular", 200)));
        var rule = new SolveLeastSampledMission(choice(0, 1));
        var expected = new SolveMission(captured.snapshotId(), "rare");

        // Unknowns make Popular more sampled despite its lower known count and higher expected reward.
        assertThat(rule.propose(missionContext(captured, catalog)).map(Decision::action)).contains(expected);

        // New confirmed stats do not change the saved counts used for arbitration.
        var later = new DecisionContext(
                new GameStats(2, 20, 3, 10, 10, 8),
                captured,
                null,
                7,
                Map.of(),
                null,
                catalog,
                false
        );
        assertThat(rule.propose(later).map(Decision::action)).contains(expected);
    }

    @Test
    void ranksUnseenExactLabelsAtZeroAndIgnoresUnlabeledAds() {
        var catalog = List.of(estimate("Gamble!", "0", 0, 1));
        var unseen = List.of("gamble!", "Gamble", " Gamble! ");
        var captured = board(List.of(
                ad("known", "Gamble!", 1),
                ad("gamble!", unseen.get(0), 1),
                ad("Gamble", unseen.get(1), 1),
                ad(" Gamble! ", unseen.get(2), 1),
                ad("null-label", null, 100),
                ad("unicode-blank", " \u00a0\u0085\u202f", 100)
        ));

        for (int index = 0; index < unseen.size(); index++) {
            var rule = new SolveLeastSampledMission(choice(index, unseen.size()));
            assertThat(rule.propose(missionContext(captured, catalog)).map(Decision::action))
                    .contains(new SolveMission(captured.snapshotId(), unseen.get(index)));
        }
    }

    @Test
    void drawsFromEachTiedAdEvenWhenSeveralShareOneLabel() {
        var catalog = List.of(
                new MissionDifficulty("First", 0, 0, 2, null, null),
                estimate("Second", "1", 2, 0),
                estimate("More", "1", 1L << 32, 0)
        );
        var tiedIds = List.of("first", "second", "third");
        var captured = board(List.of(
                ad("first", "First", 1),
                ad("more", "More", 100),
                ad("second", "Second", 10),
                ad("third", "First", 20)
        ));

        for (int index = 0; index < tiedIds.size(); index++) {
            var rule = new SolveLeastSampledMission(choice(index, tiedIds.size()));
            assertThat(rule.propose(missionContext(captured, catalog)).map(Decision::action))
                    .contains(new SolveMission(captured.snapshotId(), tiedIds.get(index)));
        }
    }

    @Test
    void fallsBackAcrossUnlabeledEligibleAdsAndPreservesBoardHandling() {
        var encoded = ad("encoded-low-count", Map.of("encrypted", 1));
        var captured = board(List.of(ad("no-label", null, 1), ad("blank-label", " \u00a0 ", 1), encoded));
        var rule = new SolveLeastSampledMission(choice(1, 2));

        assertThat(rule.propose(missionContext(captured, List.of())).map(Decision::action))
                .contains(new SolveMission(captured.snapshotId(), "blank-label"));
        assertThat(rule.propose(missionContext(null, List.of())).map(Decision::action))
                .contains(new CaptureBoard());
        assertThat(rule.propose(missionContext(board(List.of()), List.of()))).isEmpty();
        assertThat(rule.propose(missionContext(board(List.of(encoded)), List.of()))).isEmpty();
    }

    @Test
    void treatsEachNonblankLabelAsUnsampledWithAnEmptyCatalog() {
        var captured = board(List.of(
                ad("first", "First", 1),
                ad("second", "Second", 2),
                ad("blank-label", "", 100)
        ));
        var rule = new SolveLeastSampledMission(choice(1, 2));

        assertThat(rule.propose(missionContext(captured, List.of())).map(Decision::action))
                .contains(new SolveMission(captured.snapshotId(), "second"));
    }

    private static MissionDifficulty estimate(String label, String probability, long successes, long failures) {
        return new MissionDifficulty(
                label,
                successes,
                failures,
                0,
                probability == null ? null : new BigDecimal(probability),
                null
        );
    }

    private static DecisionContext missionContext(NoticeBoard board, List<MissionDifficulty> estimates) {
        return new DecisionContext(
                new GameStats(3, 0, 2, 0, 0, 0),
                board,
                null,
                null,
                Map.of(),
                null,
                estimates,
                false
        );
    }
}
