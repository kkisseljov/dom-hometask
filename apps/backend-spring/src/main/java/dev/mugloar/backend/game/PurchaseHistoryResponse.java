package dev.mugloar.backend.game;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.shop.PurchaseAttempt;
import dev.mugloar.backend.game.shop.PurchaseStats;

import java.util.List;
import java.util.UUID;

record PurchaseHistoryResponse(UUID sessionId, List<Attempt> attempts) {

    static PurchaseHistoryResponse from(UUID sessionId, List<PurchaseAttempt> attempts) {
        return new PurchaseHistoryResponse(sessionId, attempts.stream().map(Attempt::from).toList());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Attempt(
            UUID attemptId,
            UUID shopSnapshotId,
            String itemId,
            String itemName,
            int cost,
            Boolean shoppingSuccess,
            String errorCode,
            Stats before,
            Stats after
    ) {
        static Attempt from(PurchaseAttempt attempt) {
            var offer = attempt.getOffer();
            return new Attempt(
                    attempt.getId(),
                    offer.getSnapshotId(),
                    offer.getItemId(),
                    offer.getName(),
                    offer.getCost(),
                    attempt.getShoppingSuccess(),
                    attempt.getErrorCode(),
                    Stats.from(attempt.getBefore()),
                    Stats.from(attempt.getAfter())
            );
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Stats(
            Integer gold,
            Integer lives,
            Integer level,
            Integer turn
    ) {
        static Stats from(PurchaseStats stats) {
            return stats == null ? null : new Stats(stats.gold(), stats.lives(), stats.level(), stats.turn());
        }
    }
}
