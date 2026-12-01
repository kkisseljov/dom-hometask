package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.decision.AutoPlayAction;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionContext.ConfirmedPurchase;
import dev.mugloar.backend.automation.decision.DecisionContext.ShopCapture;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.automation.profile.AutoPlayProfile;
import dev.mugloar.backend.automation.profile.RandomWithHealingProfile;
import dev.mugloar.backend.automation.profile.RandomWithShopProfile;
import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.board.BoardService.NoticeBoard;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopResponse;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.*;
import static org.assertj.core.api.Assertions.assertThat;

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
                null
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
                purchase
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
        return new BoardAd(UUID.randomUUID(), null, id, "Mission", 15, 5, null, extraFields);
    }
}
