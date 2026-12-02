package dev.mugloar.backend.game.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mugloar.backend.game.session.GameStats;

import static dev.mugloar.backend.game.GameApiPayload.bool;
import static dev.mugloar.backend.game.GameApiPayload.integer;

final class PurchasePayload {

    private PurchasePayload() {}

    static boolean shoppingSuccess(JsonNode payload) {
        return bool(payload, "shoppingSuccess");
    }

    static GameStats purchaseStats(JsonNode payload, GameStats previous) {
        int lives = integer(payload.path("lives"), "lives");
        if (lives < 0) {
            throw new IllegalArgumentException("Negative upstream lives");
        }

        return new GameStats(
                lives,
                integer(payload.path("gold"), "gold"),
                integer(payload.path("level"), "level"),
                previous == null ? null : previous.getScore(),
                previous == null ? null : previous.getHighScore(),
                integer(payload.path("turn"), "turn")
        );
    }
}
