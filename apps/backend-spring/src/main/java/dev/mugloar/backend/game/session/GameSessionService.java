package dev.mugloar.backend.game.session;

import dev.mugloar.backend.game.GameApiPayload;
import dev.mugloar.backend.game.GameServiceException;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

import static dev.mugloar.backend.game.GameServiceException.Code.INVALID_REQUEST;
import static dev.mugloar.backend.game.GameServiceException.Code.SESSION_NOT_FOUND;
import static dev.mugloar.backend.game.GameServiceException.Code.UPSTREAM_ERROR;

@Service
@RequiredArgsConstructor
public class GameSessionService {

    private final MugloarClient client;
    private final GameSessionRepository sessions;

    /**
     * Starts upstream and saves a session in one database transaction. A failed Start leaves no
     * session row. Any exchanges already archived survive a database rollback.
     */
    @Transactional
    public GameSession startManualGame() {
        return startGame("MANUAL", null);
    }

    /** Uses the same Start transaction and archive behavior as manual play. */
    @Transactional
    public GameSession startAutomatedGame(String profileKey) {
        if (profileKey == null || profileKey.isBlank()) {
            throw new GameServiceException(INVALID_REQUEST, "An automated profile is required.");
        }
        return startGame("AUTOMATED", profileKey);
    }

    private GameSession startGame(String playMode, String profileKey) {
        var apiSession = new GameApiSession(UUID.randomUUID(), playMode);
        GameSession session;
        try {
            GameApiResult result = client.start(apiSession);
            session = new GameSession(
                    apiSession.sessionId(),
                    GameApiPayload.id(result.payload(), "gameId"),
                    result.exchange().exchangeId(),
                    apiSession.playMode(),
                    profileKey,
                    "ACTIVE",
                    null,
                    Instant.now(),
                    null,
                    GameApiPayload.stats(result.payload(), null),
                    null,
                    null
            );
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameServiceException(UPSTREAM_ERROR, null, failure);
        }
        return sessions.save(session);
    }

    @Transactional(readOnly = true)
    GameSession readSession(UUID sessionId) {
        if (sessionId == null) {
            throw new GameServiceException(INVALID_REQUEST, "A session ID is required.");
        }
        return sessions.findById(sessionId)
                .orElseThrow(() -> new GameServiceException(SESSION_NOT_FOUND));
    }
}
