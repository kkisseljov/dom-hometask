package dev.mugloar.backend.automation;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionContext.ShopCapture;
import dev.mugloar.backend.automation.rules.BuyUpgrades;
import dev.mugloar.backend.automation.rules.BuyUpgrades.UpgradeTier;
import dev.mugloar.backend.automation.rules.HealAtOneLife;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.game.shop.ShopResponse;
import dev.mugloar.backend.game.shop.ShopResponse.Item;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.LAST_CHOICE;
import static dev.mugloar.backend.automation.AutoPlayDecisionFixtures.choice;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureShop;
import static org.assertj.core.api.Assertions.assertThat;

class UpgradePurchaseRuleTest {

    @Test
    void requiresStrictGoldThresholdsAndChoosesWithinTheHighestEligibleTier() {
        var offers = new ShopResponse(UUID.randomUUID(), List.of(
                item("cs", 100), item("wax", 150), item("ch", 500), item("iron", 600)
        ));
        var first = standardUpgrades(choice(0, 2));
        var last = standardUpgrades(choice(1, 2));

        assertThat(first.propose(context(400, 0, Map.of(), offers))).isEmpty();
        assertThat(first.propose(context(401, 0, Map.of(), offers)).map(Decision::action))
                .contains(new BuyItem(offers.shopSnapshotId(), "cs"));
        assertThat(last.propose(context(1_200, 0, Map.of(), offers)).map(Decision::action))
                .contains(new BuyItem(offers.shopSnapshotId(), "wax"));
        assertThat(first.propose(context(1_201, 0, Map.of(), offers)).map(Decision::action))
                .contains(new BuyItem(offers.shopSnapshotId(), "ch"));
        assertThat(last.propose(context(1_201, 0, Map.of(), offers)).map(Decision::action))
                .contains(new BuyItem(offers.shopSnapshotId(), "iron"));
    }

    @Test
    void waitsFiveTurnsAfterAnUpgradeAndIgnoresLaterHealing() {
        var rule = standardUpgrades(LAST_CHOICE);
        var offers = new ShopResponse(UUID.randomUUID(), List.of(item("wax", 150)));
        var purchases = Map.of("iron", 6, "hpot", 11);

        assertThat(rule.propose(context(401, 10, Map.of("iron", 6), null))).isEmpty();
        assertThat(rule.propose(context(401, 10, Map.of("iron", 6), offers))).isEmpty();
        assertThat(rule.propose(context(401, 11, purchases, null)).map(Decision::action)).contains(new CaptureShop());
        assertThat(rule.propose(context(401, 11, purchases, offers)).map(Decision::action))
                .contains(new BuyItem(offers.shopSnapshotId(), "wax"));
    }

    @Test
    void fallsBackToAffordableBasicOffersAndIgnoresUnrelatedItems() {
        var rule = standardUpgrades(choice(0, 1));
        var potion = item("hpot", 50);
        var premium = item("iron", 1_300);
        var offers = new ShopResponse(UUID.randomUUID(), List.of(potion, premium, item("cs", 100)));
        var withoutBasic = new ShopResponse(UUID.randomUUID(), List.of(potion, premium));

        assertThat(rule.propose(context(1_201, 10, Map.of(), offers)).map(Decision::action))
                .contains(new BuyItem(offers.shopSnapshotId(), "cs"));
        assertThat(rule.propose(context(1_201, 10, Map.of(), withoutBasic))).isEmpty();
    }

    @Test
    void acceptsCustomItemsAndPriorityWithOptionalThresholdAndCooldown() {
        var rule = new BuyUpgrades(
                17,
                null,
                List.of(new UpgradeTier(null, Set.of("custom"))),
                choice(0, 1)
        );
        var offers = new ShopResponse(UUID.randomUUID(), List.of(item("wax", 10), item("custom", 20)));
        var purchases = Map.of("custom", 6);

        assertThat(rule.propose(context(19, 6, purchases, offers))).isEmpty();
        var proposal = rule.propose(context(20, 6, purchases, offers)).orElseThrow();
        assertThat(proposal.action()).isEqualTo(new BuyItem(offers.shopSnapshotId(), "custom"));
        assertThat(proposal.priority()).isEqualTo(17);
    }

    @Test
    void healingWaitsOneTurnAfterAPotionResultWithLivesStillAtOne() {
        var healing = new HealAtOneLife();
        var offers = new ShopResponse(UUID.randomUUID(), List.of(item("hpot", 50)));
        var capture = new ShopCapture(offers, 2);
        var purchases = Map.of("hpot", 6, "wax", 7);

        assertThat(healing.propose(new DecisionContext(
                new GameStats(1, 200, 0, 0, 0, 6),
                null,
                capture,
                5,
                Map.of("hpot", 6),
                null,
                List.of(),
                false
        ))).isEmpty();
        assertThat(healing.propose(new DecisionContext(
                new GameStats(1, 200, 0, 0, 0, 7),
                null,
                capture,
                6,
                purchases,
                null,
                List.of(),
                false
        )).map(Decision::action)).contains(new BuyItem(offers.shopSnapshotId(), "hpot"));
    }

    private static BuyUpgrades standardUpgrades(RandomGenerator random) {
        return new BuyUpgrades(
                15,
                5,
                List.of(
                        new UpgradeTier(1_200, Set.of("ch", "iron")),
                        new UpgradeTier(400, Set.of("cs", "wax"))
                ),
                random
        );
    }

    private static Item item(String id, int price) {
        return new Item(id, id, price, "");
    }

    private static DecisionContext context(int gold, int turn, Map<String, Integer> purchases, ShopResponse shop) {
        return new DecisionContext(
                new GameStats(2, gold, 2, 0, 0, turn),
                null,
                shop == null ? null : new ShopCapture(shop, turn),
                null,
                purchases,
                null,
                List.of(),
                false
        );
    }
}
