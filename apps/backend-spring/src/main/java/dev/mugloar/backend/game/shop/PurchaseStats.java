package dev.mugloar.backend.game.shop;

import dev.mugloar.backend.game.history.GameStats;
import jakarta.persistence.Embeddable;

@Embeddable
public record PurchaseStats(Integer gold, Integer lives, Integer level, Integer turn) {

    public static PurchaseStats from(GameStats stats) {
        return stats == null ? null : new PurchaseStats(
                stats.getGold(),
                stats.getLives(),
                stats.getLevel(),
                stats.getTurn()
        );
    }
}
