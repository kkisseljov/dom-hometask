package dev.mugloar.backend.game;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.history.GameSession;
import dev.mugloar.backend.game.history.GameStats;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
record SessionResponse(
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
    static SessionResponse from(GameSession session) {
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

    static GameStats statsOrEmpty(GameStats stats) {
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
