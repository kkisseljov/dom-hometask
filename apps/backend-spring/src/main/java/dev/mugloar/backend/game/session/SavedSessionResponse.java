package dev.mugloar.backend.game.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.reputation.ReputationObservationResponse;

import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
record SavedSessionResponse(
        UUID sessionId,
        String playMode,
        String profileVersion,
        String status,
        String closeReason,
        Instant lastResponseAt,
        Instant closedAt,
        Integer lives,
        Integer gold,
        Integer level,
        Integer score,
        Integer highScore,
        Integer turn,
        ReputationObservationResponse latestReputation
) {
    static SavedSessionResponse from(GameSessionService.SessionWithReputation entry) {
        var session = entry.session();
        var stats = SessionResponse.statsOrEmpty(session.getStats());
        var reputation = entry.latestReputation();
        return new SavedSessionResponse(
                session.getId(),
                session.getPlayMode(),
                session.getProfileVersion(),
                session.getStatus(),
                session.getCloseReason(),
                session.getLastResponseAt(),
                session.getClosedAt(),
                stats.getLives(),
                stats.getGold(),
                stats.getLevel(),
                stats.getScore(),
                stats.getHighScore(),
                stats.getTurn(),
                reputation == null ? null : ReputationObservationResponse.from(reputation)
        );
    }
}
