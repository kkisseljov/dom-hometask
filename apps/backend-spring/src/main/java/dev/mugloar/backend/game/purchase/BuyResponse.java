package dev.mugloar.backend.game.purchase;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.session.GameSession;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record BuyResponse(
        UUID attemptId,
        UUID sessionId,
        boolean shoppingSuccess,
        String status,
        String closeReason,
        Integer gold,
        Integer lives,
        Integer level,
        Integer score,
        Integer highScore,
        Integer turn
) {
    public static BuyResponse from(GameSession session, UUID attemptId, boolean success) {
        var stats = session.getStats();
        return new BuyResponse(
                attemptId,
                session.getId(),
                success,
                session.getStatus(),
                session.getCloseReason(),
                stats.getGold(),
                stats.getLives(),
                stats.getLevel(),
                stats.getScore(),
                stats.getHighScore(),
                stats.getTurn()
        );
    }
}
