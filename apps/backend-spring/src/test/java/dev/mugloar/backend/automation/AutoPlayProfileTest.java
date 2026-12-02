package dev.mugloar.backend.automation;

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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.LAST_CHOICE;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.ad;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.board;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.choice;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureBoard;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureShop;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.InvestigateReputation;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.SolveMission;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AutoPlayProfileTest {

    private final AutoPlayProfile baseline = RandomWithShopProfile.create(LAST_CHOICE);
    private final AutoPlayProfile healing = RandomWithHealingProfile.create(LAST_CHOICE);

    @Test
    void afterSolveRequiresAUniqueSuccessfulAttemptAndPreservesCurrentSelections() {
        var profile = AutoPlayProfileRegistry.create("reputation-after-solve-v1", LAST_CHOICE);
        var session = mock(GameSession.class);
        var stats = new GameStats(1, 50, 2, 0, 0, 2);
        when(session.getStats()).thenReturn(stats);
        var state = new AutoPlayRunState();
        state.confirmStart(session);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new CaptureShop());

        state.confirmSolve(session, true);
        var board = board(List.of(ad("plain", Map.of())));
        state.confirmBoardCapture(board);
        var shop = shop("hpot", 50);
        state.confirmShopCapture(shop);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new InvestigateReputation());

        // The measurement consumes the successful Solve and preserves both captures.
        var observation = observationAt(2);
        state.confirmReputation(observation);
        var next = state.context();
        assertThat(next.latestReputation()).isSameAs(observation);
        assertThat(next.stats()).isSameAs(stats);
        assertThat(next.board()).isSameAs(board);
        assertThat(next.shop().response()).isSameAs(shop);
        assertThat(profile.decide(next).map(Decision::action))
                .contains(new BuyItem(shop.shopSnapshotId(), "hpot"));

        // A successful Solve cannot trigger a measurement once there are no lives.
        when(session.getStats()).thenReturn(new GameStats(0, 50, 2, 0, 0, 4));
        state.confirmSolve(session, true);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new CaptureBoard());
    }

    @Test
    void intervalConsumesPendingSuccessOnlyOnceAtTheThreshold() {
        var profile = AutoPlayProfileRegistry.create("reputation-after-solve-5-turn-min-v1", LAST_CHOICE);
        var session = mock(GameSession.class);
        var state = new AutoPlayRunState();
        when(session.getStats()).thenReturn(new GameStats(3, 0, 2, 0, 0, 5));
        state.confirmStart(session);
        state.confirmSolve(session, false);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new CaptureBoard());

        // The first successful Solve crosses the initial threshold.
        when(session.getStats()).thenReturn(new GameStats(3, 0, 2, 0, 0, 6));
        state.confirmSolve(session, true);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new InvestigateReputation());
        state.confirmReputation(observationAt(6));

        // The next success stays pending until a later action reaches turn 11.
        when(session.getStats()).thenReturn(new GameStats(3, 0, 2, 0, 0, 10));
        state.confirmSolve(session, true);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new CaptureBoard());

        when(session.getStats()).thenReturn(new GameStats(2, 0, 2, 0, 0, 11));
        state.confirmSolve(session, false);
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new InvestigateReputation());

        state.confirmReputation(observationAt(11));
        assertThat(state.context().reputationMeasurementPending()).isFalse();
        assertThat(profile.decide(state.context()).map(Decision::action))
                .contains(new CaptureBoard());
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
        var rules = List.of(
                recordingRule(seen, new Decision(new CaptureShop(), 1, "Lower priority")),
                recordingRule(seen, new Decision(new CaptureBoard(), 2, "First highest priority")),
                recordingRule(seen, new Decision(new CaptureShop(), 2, "Second highest priority"))
        );
        var profile = new AutoPlayProfile("example", rules);
        var context = context(5, 50, null, null);

        assertThat(profile.decide(context).map(Decision::action))
                .contains(new CaptureBoard());
        assertThat(seen).hasSize(3).allSatisfy(value -> assertThat(value).isSameAs(context));
    }

    @Test
    void prioritizesDueShopAndReevaluatesAfterCaptureWithExactAffordability() {
        var board = board(List.of(ad("plain", Map.of())));
        assertThat(action(context(4, 50, null, null))).isEqualTo(new CaptureBoard());
        assertThat(action(context(4, 50, board, null))).isEqualTo(new SolveMission(board.snapshotId(), "plain"));

        var beforeCapture = context(5, 50, null, null);
        var proposals = baseline.rules().stream()
                .map(rule -> rule.propose(beforeCapture).orElseThrow().action());
        assertThat(proposals)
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

        assertThat(profile.decide(context(0, 0, mixed, null)).map(Decision::action))
                .contains(new SolveMission(mixed.snapshotId(), "first-decoded"));
    }

    @Test
    void healingPreemptsTheProbeAndAnInvalidatedBoardNeedsCapture() {
        var profile = Rot13ProbeWithHealingProfile.create(LAST_CHOICE);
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
        assertThat(profile.decide(noShop).map(Decision::action))
                .contains(new CaptureShop());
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
        assertThat(profile.decide(readyToBuy).map(Decision::action))
                .contains(new BuyItem(potionShop.shopSnapshotId(), "hpot"));
        assertThat(profile.decide(context(2, 0, null, potionShop)).map(Decision::action))
                .contains(new CaptureBoard());
    }

    @Test
    void delegatesPlainAndUnavailableBoardsToRandomMissionSelection() {
        var profile = Rot13ProbeWithHealingProfile.create(choice(1, 2));
        var first = ad("first-plain", null);
        var second = ad("second-plain", null);
        var raw = ad("raw-rot13", Map.of("encrypted", 2));
        var mixed = board(List.of(first, raw, second));
        var plain = board(List.of(first, second));

        assertThat(profile.decide(context(0, 0, mixed, null)).map(Decision::action))
                .contains(new SolveMission(mixed.snapshotId(), "second-plain"));
        assertThat(profile.decide(context(0, 0, plain, null)).map(Decision::action))
                .contains(new SolveMission(plain.snapshotId(), "second-plain"));
        assertThat(profile.decide(context(0, 0, board(List.of(raw)), null))).isEmpty();
        assertThat(profile.decide(context(0, 0, board(List.of()), null))).isEmpty();
        assertThat(profile.decide(context(0, 0, null, null)).map(Decision::action))
                .contains(new CaptureBoard());
    }

    private static BoardAd normalizedAd(String decodedId, Object marker) {
        var ad = mock(BoardAd.class);
        when(ad.isEncodingNormalized()).thenReturn(true);
        when(ad.getAdId()).thenReturn(decodedId);
        when(ad.getExtraFields()).thenReturn(Map.of("encrypted", marker));
        return ad;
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
        var capture = shop == null ? null : new ShopCapture(shop, turn);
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
}
