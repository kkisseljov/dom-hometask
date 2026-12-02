package dev.mugloar.backend.automation.rules;

import dev.mugloar.backend.automation.decision.Decision;
import dev.mugloar.backend.automation.decision.DecisionContext;
import dev.mugloar.backend.automation.decision.DecisionRule;
import dev.mugloar.backend.game.shop.ShopResponse;

import java.util.List;
import java.util.Optional;
import java.util.random.RandomGenerator;

import static dev.mugloar.backend.automation.decision.AutoPlayAction.BuyItem;
import static dev.mugloar.backend.automation.decision.AutoPlayAction.CaptureShop;

/**
 * Selects an affordable offer when enough confirmed turns have passed since the previous Buy dispatch.
 */
public record BuyWithMinimumInterval(int interval, RandomGenerator random) implements DecisionRule {

    private static final int PRIORITY = 20;

    /**
     * Requires a positive number of turns between purchase attempts.
     */
    public BuyWithMinimumInterval {
        if (interval <= 0) {
            throw new IllegalArgumentException("The purchase interval must be positive");
        }
    }

    /**
     * Proposes a shop capture or Buy when eligible. An unaffordable opportunity leaves the interval unchanged.
     */
    @Override
    public Optional<Decision> propose(DecisionContext context) {
        long lastBuyTurn = context.lastBuyDispatchTurn() == null
                ? 0
                : context.lastBuyDispatchTurn();

        if (context.stats().getTurn() < lastBuyTurn + interval) {
            return Optional.empty();
        }

        if (context.shop() == null) {
            return Optional.of(new Decision(
                    new CaptureShop(), PRIORITY, "Shop offers needed")
            );
        }

        var affordable = affordableOffers(context);
        if (affordable.isEmpty()) {
            return Optional.empty();
        }

        var item = affordable.get(random.nextInt(affordable.size()));

        return Optional.of(new Decision(
                new BuyItem(context.shop().response().shopSnapshotId(), item.id()),
                PRIORITY,
                "Affordable offer at confirmed turn " + context.stats().getTurn()
        ));
    }

    /**
     * Filters offers by captured price and confirmed gold.
     */
    private List<ShopResponse.Item> affordableOffers(DecisionContext context) {
        return context.shop().response().items().stream()
                .filter(item -> item.cost() <= context.stats().getGold())
                .toList();
    }
}
