package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureShop;
import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;

import java.util.Optional;

/**
 * Prioritizes an affordable healing potion during a one-life episode.
 * A rejected potion in the latest observed Buy suppresses the rule while that purchase remains
 * the latest one at the current life count.
 */
public final class HealAtOneLife implements DecisionRule {

    private static final String POTION_ID = "hpot";
    private static final int PRIORITY = 20;
    private static final int OBSERVED_POTION_PRICE = 50;

    @Override
    public Optional<Decision> propose(DecisionContext context) {
        var purchase = context.lastPurchaseAtCurrentLives();

        boolean rejectedPotion = purchase != null
                && !purchase.success()
                && POTION_ID.equals(purchase.itemId());

        if (context.stats().getLives() != 1 || rejectedPotion) {
            return Optional.empty();
        }

        int gold = context.stats().getGold();
        if (context.shop() == null) {
            // Use the historically observed price only to decide whether to capture unknown offers.
            if (gold < OBSERVED_POTION_PRICE) {
                return Optional.empty();
            }

            return Optional.of(new Decision(
                    new CaptureShop(), PRIORITY, "Healing offer needed")
            );
        }

        var shop = context.shop().response();
        return shop.items().stream()
                .filter(item -> POTION_ID.equals(item.id()) && item.cost() <= gold)
                .findFirst()
                .map(item -> new Decision(
                        new BuyItem(shop.shopSnapshotId(), item.id()),
                        PRIORITY,
                        "Affordable healing potion at one life"
                ));
    }
}
