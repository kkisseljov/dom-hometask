package dev.mugloar.backend.game.solve;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.SessionResponse;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record SolveResponse(
        UUID attemptId,
        UUID sessionId,
        String status,
        String closeReason,
        Boolean success,
        String message,
        Integer lives,
        Integer gold,
        Integer level,
        Integer score,
        Integer highScore,
        Integer turn
) {
    public static SolveResponse from(GameSession session, SolveAttempt attempt) {
        var stats = SessionResponse.statsOrEmpty(session.getStats());
        return new SolveResponse(
                attempt.getId(),
                session.getId(),
                session.getStatus(),
                session.getCloseReason(),
                attempt.getSuccess(),
                attempt.getMessage(),
                stats.getLives(),
                stats.getGold(),
                stats.getLevel(),
                stats.getScore(),
                stats.getHighScore(),
                stats.getTurn()
        );
    }
}
