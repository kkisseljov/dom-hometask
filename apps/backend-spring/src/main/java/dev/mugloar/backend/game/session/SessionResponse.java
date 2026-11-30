package dev.mugloar.backend.game.session;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SessionResponse(
        UUID sessionId,
        String status,
        String closeReason,
        Integer lives,
        Integer gold,
        Integer level,
        Integer score,
        Integer highScore,
        Integer turn
) {
    public static SessionResponse from(GameSession session) {
        var stats = statsOrEmpty(session.getStats());
        return new SessionResponse(
                session.getId(),
                session.getStatus(),
                session.getCloseReason(),
                stats.getLives(),
                stats.getGold(),
                stats.getLevel(),
                stats.getScore(),
                stats.getHighScore(),
                stats.getTurn()
        );
    }

    public static GameStats statsOrEmpty(GameStats stats) {
        // Imported sessions can have no saved stats yet.
        return stats == null
                ? new GameStats(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                )
                : stats;
    }
}
