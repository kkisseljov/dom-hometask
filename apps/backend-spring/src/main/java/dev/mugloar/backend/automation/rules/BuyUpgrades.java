package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureShop;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.game.shop.ShopResponse;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.random.RandomGenerator;

/**
 * Buys one affordable item from the first eligible tier with offers. Configured tiers share a cooldown.
 */
public record BuyUpgrades(
        int priority,
        Integer minimumTurns,
        List<UpgradeTier> tiers,
        RandomGenerator random
) implements DecisionRule {

    /**
     * Keeps tiers in preference order. A null interval disables the cooldown.
     */
    public BuyUpgrades {
        if (minimumTurns != null && minimumTurns < 0) {
            throw new IllegalArgumentException("The upgrade interval must be nonnegative");
        }
        tiers = List.copyOf(tiers);
    }

    /**
     * Uses a strict gold threshold when supplied. A null threshold lets price determine affordability.
     */
    public record UpgradeTier(Integer goldThreshold, Set<String> itemIds) {

        public UpgradeTier {
            itemIds = Set.copyOf(itemIds);
        }

        private boolean acceptsGold(int gold) {
            return goldThreshold == null || gold > goldThreshold;
        }
    }

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        int gold = context.stats().getGold();
        var eligibleTiers = tiers.stream()
                .filter(tier -> tier.acceptsGold(gold))
                .toList();

        if (eligibleTiers.isEmpty() || upgradeOnCooldown(context)) {
            return Optional.empty();
        }

        if (context.shop() == null) {
            return Optional.of(new Decision(new CaptureShop(), priority, "Shop offers needed for an upgrade"));
        }

        var shop = context.shop().response();
        for (var tier : eligibleTiers) {
            var candidates = affordableOffers(shop, tier.itemIds(), gold);
            if (candidates.isEmpty()) {
                continue;
            }

            var item = candidates.get(random.nextInt(candidates.size()));
            return Optional.of(new Decision(
                    new BuyItem(shop.shopSnapshotId(), item.id()),
                    priority,
                    "Affordable upgrade at " + gold + " gold"
            ));
        }

        return Optional.empty();
    }

    private boolean upgradeOnCooldown(DecisionContext context) {
        if (minimumTurns == null) {
            return false;
        }

        int turn = context.stats().getTurn();
        var purchases = context.lastBuyConfirmedTurns();
        return tiers.stream()
                .flatMap(tier -> tier.itemIds().stream())
                .filter(purchases::containsKey)
                .anyMatch(itemId -> turn < (long) purchases.get(itemId) + minimumTurns);
    }

    private static List<ShopResponse.Item> affordableOffers(ShopResponse shop, Set<String> itemIds, int gold) {
        return shop.items().stream()
                .filter(item -> itemIds.contains(item.id()) && item.cost() <= gold)
                .toList();
    }
}
