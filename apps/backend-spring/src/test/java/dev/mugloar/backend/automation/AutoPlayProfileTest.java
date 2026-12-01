package dev.mugloar.backend.automation;

import dev.mugloar.backend.analytics.difficulty.MissionDifficulty;
import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionContext.ConfirmedPurchase;
import dev.mugloar.backend.automation.decision.DecisionContext.ShopCapture;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.automation.profile.AutoPlayProfile;
import dev.mugloar.backend.automation.profile.AutoPlayProfileRegistry;
import dev.mugloar.backend.automation.profile.RandomWithHealingProfile;
import dev.mugloar.backend.automation.profile.RandomWithShopProfile;
import dev.mugloar.backend.automation.profile.Rot13ProbeWithHealingProfile;
import dev.mugloar.backend.automation.rules.SolveEstimatedRewardMission;
import dev.mugloar.backend.automation.rules.SolveLeastSampledMission;
import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopResponse;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AutoPlayProfileTest {

    private final RandomGenerator lastChoice = new RandomGenerator() {
        @Override
        public long nextLong() {
            throw new AssertionError("Expected a bounded choice");
        }

        @Override
        public int nextInt(int bound) {
            return bound - 1;
        }
    };
    private final AutoPlayProfile baseline = RandomWithShopProfile.create(lastChoice);
    private final AutoPlayProfile healing = RandomWithHealingProfile.create(lastChoice);

    @Test
    void afterSolveRequiresAUniqueSuccessfulAttemptAndPreservesCurrentSelections() {
        var profile = AutoPlayProfileRegistry.create("reputation-after-solve-v1", lastChoice);
        var session = mock(GameSession.class);
        var stats = new GameStats(1, 50, 2, 0, 0, 2);
        when(session.getStats()).thenReturn(stats);
        var state = new AutoPlayRunState();
        state.confirmStart(session);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new CaptureShop());

        state.confirmSolve(session, true);
        var board = board(List.of(ad("plain", Map.of())));
        state.confirmBoardCapture(board);
        var shop = shop("hpot", 50);
        state.confirmShopCapture(shop);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new InvestigateReputation());

        var observation = observationAt(2);
        state.confirmReputation(observation);
        var next = state.context();
        assertThat(next.latestReputation()).isSameAs(observation);
        assertThat(next.stats()).isSameAs(stats);
        assertThat(next.board()).isSameAs(board);
        assertThat(next.shop().response()).isSameAs(shop);
        assertThat(profile.decide(next).orElseThrow().action()).isEqualTo(new BuyItem(shop.shopSnapshotId(), "hpot"));

        when(session.getStats()).thenReturn(new GameStats(0, 50, 2, 0, 0, 4));
        state.confirmSolve(session, true);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new CaptureBoard());
    }

    @Test
    void intervalConsumesPendingSuccessOnlyOnceAtTheThreshold() {
        var profile = AutoPlayProfileRegistry.create("reputation-after-solve-5-turn-min-v1", lastChoice);
        var session = mock(GameSession.class);
        var state = new AutoPlayRunState();
        when(session.getStats()).thenReturn(new GameStats(3, 0, 2, 0, 0, 5));
        state.confirmStart(session);
        state.confirmSolve(session, false);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new CaptureBoard());

        when(session.getStats()).thenReturn(new GameStats(3, 0, 2, 0, 0, 6));
        state.confirmSolve(session, true);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new InvestigateReputation());
        state.confirmReputation(observationAt(6));

        when(session.getStats()).thenReturn(new GameStats(3, 0, 2, 0, 0, 10));
        state.confirmSolve(session, true);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new CaptureBoard());
        when(session.getStats()).thenReturn(new GameStats(2, 0, 2, 0, 0, 11));
        state.confirmSolve(session, false);
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new InvestigateReputation());
        state.confirmReputation(observationAt(11));
        assertThat(state.context().reputationMeasurementPending()).isFalse();
        assertThat(profile.decide(state.context()).orElseThrow().action()).isEqualTo(new CaptureBoard());
    }

    private static ReputationObservation observationAt(int turn) {
        return new ReputationObservation(
                UUID.randomUUID(),
                UUID.randomUUID(),
                4,
                Instant.EPOCH,
                turn,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO
        );
    }

    @Test
    void capturesUnknownOffersAtOneLifeAndAtLeastFiftyGold() {
        var board = board(List.of(ad("plain", Map.of())));
        var mission = new SolveMission(board.snapshotId(), "plain");

        assertThat(healingAction(0, 50, board, null, null)).isEqualTo(mission);
        assertThat(healingAction(2, 50, board, null, null)).isEqualTo(mission);
        assertThat(healingAction(1, 49, board, null, null)).isEqualTo(mission);
        assertThat(healingAction(1, 50, null, null, null)).isEqualTo(new CaptureShop());
        assertThat(healingAction(1, 50, board, null, null)).isEqualTo(new CaptureShop());
    }

    @Test
    void usesTheCapturedPotionPriceAndLetsMissionsProceedWhenUnavailable() {
        var board = board(List.of(ad("plain", Map.of())));
        var mission = new SolveMission(board.snapshotId(), "plain");
        var cheap = shop("hpot", 40);
        var expensive = shop("hpot", 60);
        var otherItem = shop("upgrade", 20);

        assertThat(healingAction(1, 40, null, cheap, null)).isEqualTo(new BuyItem(cheap.shopSnapshotId(), "hpot"));
        assertThat(healingAction(1, 60, board, expensive, null))
                .isEqualTo(new BuyItem(expensive.shopSnapshotId(), "hpot"));
        assertThat(healingAction(1, 59, board, expensive, null)).isEqualTo(mission);
        assertThat(healingAction(1, 60, board, otherItem, null)).isEqualTo(mission);
    }

    @Test
    void onlyARejectedPotionInTheCurrentEpisodeSuppressesHealing() {
        var board = board(List.of(ad("plain", Map.of())));
        var shop = shop("hpot", 50);
        var buy = new BuyItem(shop.shopSnapshotId(), "hpot");

        assertThat(healingAction(1, 50, board, shop, new ConfirmedPurchase("hpot", false)))
                .isEqualTo(new SolveMission(board.snapshotId(), "plain"));
        assertThat(healingAction(1, 50, board, shop, new ConfirmedPurchase("upgrade", false))).isEqualTo(buy);
        assertThat(healingAction(1, 50, board, shop, new ConfirmedPurchase("hpot", true))).isEqualTo(buy);
    }

    @Test
    void evaluatesEveryRuleOnTheSameContextAndBreaksPriorityTiesInProfileOrder() {
        var seen = new ArrayList<DecisionContext>();
        var profile = new AutoPlayProfile("example", List.of(
                recordingRule(seen, new Decision(new CaptureShop(), 1, "Lower priority")),
                recordingRule(seen, new Decision(new CaptureBoard(), 2, "First highest priority")),
                recordingRule(seen, new Decision(new CaptureShop(), 2, "Second highest priority"))
        ));
        var context = context(5, 50, null, null);

        assertThat(profile.decide(context).orElseThrow().action()).isEqualTo(new CaptureBoard());
        assertThat(seen).hasSize(3).allSatisfy(value -> assertThat(value).isSameAs(context));
    }

    @Test
    void prioritizesDueShopAndReevaluatesAfterCaptureWithExactAffordability() {
        var board = board(List.of(ad("plain", Map.of())));
        assertThat(action(context(4, 50, null, null))).isEqualTo(new CaptureBoard());
        assertThat(action(context(4, 50, board, null))).isEqualTo(new SolveMission(board.snapshotId(), "plain"));

        var beforeCapture = context(5, 50, null, null);
        assertThat(baseline.rules().stream().map(rule -> rule.propose(beforeCapture).orElseThrow().action()))
                .containsExactly(new CaptureShop(), new CaptureBoard());
        assertThat(action(beforeCapture)).isEqualTo(new CaptureShop());

        var shop = new ShopResponse(UUID.randomUUID(), List.of(
                new ShopResponse.Item("cheap", "Cheap", 20, ""),
                new ShopResponse.Item("exact", "Exact", 50, ""),
                new ShopResponse.Item("expensive", "Expensive", 51, "")
        ));
        assertThat(action(context(5, 50, null, shop))).isEqualTo(new BuyItem(shop.shopSnapshotId(), "exact"));
        assertThat(action(context(5, 19, board, shop))).isEqualTo(new SolveMission(board.snapshotId(), "plain"));
    }

    @Test
    void selectsOnlyAmongAbsentOrNullEncryptionMarkersAndStopsOnAnIneligibleBoard() {
        var nullMarker = new HashMap<String, Object>();
        nullMarker.put("encrypted", null);
        var encoded = ad("encoded", Map.of("encrypted", 1));
        var ambiguous = ad("ambiguous", Map.of("encrypted", "maybe"));
        var messages = List.of(ad("plain", Map.of()), ad("null-marker", nullMarker), encoded, ambiguous);

        var captured = board(messages);
        assertThat(action(context(0, 0, captured, null))).isEqualTo(new SolveMission(captured.snapshotId(), "null-marker"));
        assertThat(baseline.decide(context(0, 0, board(List.of(encoded, ambiguous)), null))).isEmpty();
        assertThat(baseline.decide(context(0, 0, board(List.of()), null))).isEmpty();
    }

    @Test
    void ranksWithBothProbabilityAndReward() {
        var estimates = List.of(estimate("high", "1.0", 1, 0), estimate("low", "0.5", 1, 1));
        var higherProbabilityWins = board(List.of(ad("high", "high", 10), ad("low", "low", 18)));
        var higherRewardWins = board(List.of(ad("high", "high", 10), ad("low", "low", 22)));
        var rule = new SolveEstimatedRewardMission(lastChoice);

        assertThat(rule.propose(estimatedContext(higherProbabilityWins, estimates)).orElseThrow().action())
                .isEqualTo(new SolveMission(higherProbabilityWins.snapshotId(), "high"));
        assertThat(rule.propose(estimatedContext(higherRewardWins, estimates)).orElseThrow().action())
                .isEqualTo(new SolveMission(higherRewardWins.snapshotId(), "low"));
    }

    @Test
    void choosesOnlyAmongExactTiesAcrossScales() {
        var estimates = List.of(estimate("high", "1.00", 1, 0), estimate("low", "0.5", 1, 1));
        var encoded = new BoardAd(
                UUID.randomUUID(),
                null,
                "encoded",
                "Encoded",
                10,
                5,
                "high",
                Map.of("encrypted", 1)
        );
        var captured = board(List.of(
                ad("first", "high", 10),
                encoded,
                ad("last", "low", 20),
                ad("lower", "high", 9)
        ));

        for (int index : List.of(0, 1)) {
            var rule = new SolveEstimatedRewardMission(choice(index, 2));
            assertThat(rule.propose(estimatedContext(captured, estimates)).orElseThrow().action())
                    .isEqualTo(new SolveMission(captured.snapshotId(), index == 0 ? "first" : "last"));
        }
    }

    @Test
    void distinguishesMeasuredZeroFromMissingEstimatesAndFallsBackAcrossEligibleAds() {
        var rule = new SolveEstimatedRewardMission(lastChoice);
        var unavailable = estimate("unknown", null, 0, 0);
        var zero = estimate("Zero", "0", 0, 1);
        var captured = board(List.of(
                ad("zero", "Zero", 1),
                ad("missing-probability", "unknown", 100),
                ad("unmatched", "zero", 100),
                ad("no-label", null, 100)
        ));

        assertThat(rule.propose(estimatedContext(captured, List.of(unavailable, zero))).orElseThrow().action())
                .isEqualTo(new SolveMission(captured.snapshotId(), "zero"));

        var fallback = board(List.of(ad("unknown", "unknown", 100), ad("unmatched", "zero", 1)));
        assertThat(rule.propose(estimatedContext(fallback, List.of(unavailable, zero))).orElseThrow().action())
                .isEqualTo(new SolveMission(fallback.snapshotId(), "unmatched"));
    }

    @Test
    void requestsCaptureForMissingBoardAndStopsForEmptyOrEncodedBoard() {
        var rule = new SolveEstimatedRewardMission(lastChoice);
        var encoded = ad("encoded", Map.of("encrypted", 1));

        assertThat(rule.propose(estimatedContext(null, List.of())).orElseThrow().action())
                .isEqualTo(new CaptureBoard());
        assertThat(rule.propose(estimatedContext(board(List.of()), List.of()))).isEmpty();
        assertThat(rule.propose(estimatedContext(board(List.of(encoded)), List.of()))).isEmpty();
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
        assertThat(rule.propose(estimatedContext(captured, catalog)).orElseThrow().action()).isEqualTo(expected);

        // New confirmed stats do not change the saved counts used for arbitration.
        var later = new DecisionContext(
                new GameStats(2, 20, 3, 10, 10, 8),
                captured,
                null,
                7,
                null,
                null,
                catalog,
                false
        );
        assertThat(rule.propose(later).orElseThrow().action()).isEqualTo(expected);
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
            assertThat(rule.propose(estimatedContext(captured, catalog)).orElseThrow().action())
                    .isEqualTo(new SolveMission(captured.snapshotId(), unseen.get(index)));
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
            assertThat(rule.propose(estimatedContext(captured, catalog)).orElseThrow().action())
                    .isEqualTo(new SolveMission(captured.snapshotId(), tiedIds.get(index)));
        }
    }

    @Test
    void fallsBackAcrossUnlabeledEligibleAdsAndPreservesBoardHandling() {
        var encoded = ad("encoded-low-count", Map.of("encrypted", 1));
        var captured = board(List.of(ad("no-label", null, 1), ad("blank-label", " \u00a0 ", 1), encoded));
        var rule = new SolveLeastSampledMission(choice(1, 2));

        assertThat(rule.propose(estimatedContext(captured, List.of())).orElseThrow().action())
                .isEqualTo(new SolveMission(captured.snapshotId(), "blank-label"));
        assertThat(rule.propose(estimatedContext(null, List.of())).orElseThrow().action())
                .isEqualTo(new CaptureBoard());
        assertThat(rule.propose(estimatedContext(board(List.of()), List.of()))).isEmpty();
        assertThat(rule.propose(estimatedContext(board(List.of(encoded)), List.of()))).isEmpty();
    }

    @Test
    void treatsEachNonblankLabelAsUnsampledWithAnEmptyCatalog() {
        var captured = board(List.of(
                ad("first", "First", 1),
                ad("second", "Second", 2),
                ad("blank-label", "", 100)
        ));
        var rule = new SolveLeastSampledMission(choice(1, 2));

        assertThat(rule.propose(estimatedContext(captured, List.of())).orElseThrow().action())
                .isEqualTo(new SolveMission(captured.snapshotId(), "second"));
    }

    @Test
    void probesTheFirstNormalizedNumericRot13AdOnTheCurrentBoard() {
        var profile = Rot13ProbeWithHealingProfile.create(choice(0, 1));
        var mixed = board(List.of(
                ad("plain", null),
                normalizedAd("string-marker", "2"),
                normalizedAd("near-marker", new BigDecimal("2.00000000000000000001")),
                normalizedAd("base64", 1),
                normalizedAd("first-decoded", new BigDecimal("2.0")),
                normalizedAd("second-decoded", 2)
        ));

        assertThat(profile.decide(context(0, 0, mixed, null)).orElseThrow().action())
                .isEqualTo(new SolveMission(mixed.snapshotId(), "first-decoded"));
    }

    @Test
    void healingPreemptsTheProbeAndAnInvalidatedBoardNeedsCapture() {
        var profile = Rot13ProbeWithHealingProfile.create(lastChoice);
        var mixed = board(List.of(ad("plain", null), normalizedAd("decoded", 2)));
        var potionShop = shop("hpot", 50);
        var capturedShop = new ShopCapture(potionShop, 1);
        var oneLife = new GameStats(1, 50, 2, 0, 0, 1);

        var noShop = new DecisionContext(
                oneLife,
                mixed,
                null,
                null,
                null,
                null,
                List.of(),
                false
        );
        assertThat(profile.decide(noShop)
                .orElseThrow().action()).isEqualTo(new CaptureShop());
        var readyToBuy = new DecisionContext(
                oneLife,
                mixed,
                capturedShop,
                null,
                null,
                null,
                List.of(),
                false
        );
        assertThat(profile.decide(readyToBuy).orElseThrow().action())
                .isEqualTo(new BuyItem(potionShop.shopSnapshotId(), "hpot"));
        assertThat(profile.decide(context(2, 0, null, potionShop)).orElseThrow().action())
                .isEqualTo(new CaptureBoard());
    }

    @Test
    void delegatesPlainAndUnavailableBoardsToRandomMissionSelection() {
        var profile = Rot13ProbeWithHealingProfile.create(choice(1, 2));
        var first = ad("first-plain", null);
        var second = ad("second-plain", null);
        var raw = ad("raw-rot13", Map.of("encrypted", 2));
        var mixed = board(List.of(first, raw, second));
        var plain = board(List.of(first, second));

        assertThat(profile.decide(context(0, 0, mixed, null)).orElseThrow().action())
                .isEqualTo(new SolveMission(mixed.snapshotId(), "second-plain"));
        assertThat(profile.decide(context(0, 0, plain, null)).orElseThrow().action())
                .isEqualTo(new SolveMission(plain.snapshotId(), "second-plain"));
        assertThat(profile.decide(context(0, 0, board(List.of(raw)), null))).isEmpty();
        assertThat(profile.decide(context(0, 0, board(List.of()), null))).isEmpty();
        assertThat(profile.decide(context(0, 0, null, null)).orElseThrow().action())
                .isEqualTo(new CaptureBoard());
    }

    private static BoardAd normalizedAd(String decodedId, Object marker) {
        var ad = mock(BoardAd.class);
        when(ad.isEncodingNormalized()).thenReturn(true);
        when(ad.getAdId()).thenReturn(decodedId);
        when(ad.getExtraFields()).thenReturn(Map.of("encrypted", marker));
        return ad;
    }

    private static RandomGenerator choice(int index, int expectedBound) {
        return new RandomGenerator() {
            @Override
            public long nextLong() {
                throw new AssertionError("Expected a bounded choice");
            }

            @Override
            public int nextInt(int bound) {
                assertThat(bound).isEqualTo(expectedBound);
                return index;
            }
        };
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

    private static BoardAd ad(String id, String label, int reward) {
        return new BoardAd(
                UUID.randomUUID(),
                null,
                id,
                "Mission",
                reward,
                5,
                label,
                Map.of()
        );
    }

    private static DecisionContext estimatedContext(NoticeBoard board, List<MissionDifficulty> estimates) {
        return new DecisionContext(
                new GameStats(3, 0, 2, 0, 0, 0),
                board,
                null,
                null,
                null,
                null,
                estimates,
                false
        );
    }

    private AutoPlayAction action(DecisionContext context) {
        return baseline.decide(context).orElseThrow().action();
    }

    private static DecisionRule recordingRule(List<DecisionContext> seen, Decision proposal) {
        return context -> {
            seen.add(context);
            return Optional.of(proposal);
        };
    }

    private static DecisionContext context(int turn, int gold, NoticeBoard board, ShopResponse shop) {
        var capture = shop == null ? null : new DecisionContext.ShopCapture(shop, turn);
        return new DecisionContext(
                new GameStats(3, gold, 2, 0, 0, turn),
                board,
                capture,
                null,
                null,
                null,
                List.of(),
                false
        );
    }

    private AutoPlayAction healingAction(
            int lives,
            int gold,
            NoticeBoard board,
            ShopResponse shop,
            ConfirmedPurchase purchase
    ) {
        var capture = shop == null ? null : new ShopCapture(shop, 1);
        var decisionContext = new DecisionContext(
                new GameStats(lives, gold, 2, 0, 0, 8),
                board,
                capture,
                null,
                null,
                purchase,
                List.of(),
                false
        );
        return healing.decide(decisionContext).orElseThrow().action();
    }

    private static ShopResponse shop(String itemId, int cost) {
        return new ShopResponse(UUID.randomUUID(), List.of(new ShopResponse.Item(itemId, itemId, cost, "")));
    }

    private static NoticeBoard board(List<BoardAd> ads) {
        return new NoticeBoard(UUID.randomUUID(), ads);
    }

    private static BoardAd ad(String id, Map<String, Object> extraFields) {
        return new BoardAd(
                UUID.randomUUID(),
                null,
                id,
                "Mission",
                15,
                5,
                null,
                extraFields
        );
    }
}
