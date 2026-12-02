package dev.mugloar.backend.game.session;

import dev.mugloar.backend.game.GameApiPayload;
import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.reputation.ReputationObservationRepository;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static dev.mugloar.backend.game.GameOperationException.Code.INVALID_REQUEST;
import static dev.mugloar.backend.game.GameOperationException.Code.SESSION_NOT_FOUND;
import static dev.mugloar.backend.game.GameOperationException.Code.UPSTREAM_ERROR;

/**
 * Starts and closes local sessions and reads saved state for the session API.
 */
@Service
@RequiredArgsConstructor
public class GameSessionService {

    private static final Sort SAVED_SESSION_ORDER = Sort.by(
            Sort.Order.desc("lastResponseAt").nullsLast(),
            Sort.Order.desc("id")
    );

    private final MugloarClient client;
    private final GameSessionRepository sessions;
    private final ReputationObservationRepository observations;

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
            throw new GameOperationException(INVALID_REQUEST, "An automated profile is required.");
        }
        return startGame("AUTOMATED", profileKey);
    }

    /** Holds the session row lock through commit while recording a local stream disconnect. */
    @Transactional
    public void interruptDisconnectedRun(UUID sessionId) {
        var session = sessions.findForUpdate(sessionId)
                .orElseThrow(() -> new GameOperationException(SESSION_NOT_FOUND));

        if ("ACTIVE".equals(session.getStatus())) {
            session.interruptLocally("CLIENT_DISCONNECTED", Instant.now());
        }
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
            throw new GameOperationException(UPSTREAM_ERROR, null, failure);
        }

        return sessions.save(session);
    }

    @Transactional(readOnly = true)
    GameSession readSession(UUID sessionId) {
        if (sessionId == null) {
            throw new GameOperationException(INVALID_REQUEST, "A session ID is required.");
        }

        return sessions.findById(sessionId)
                .orElseThrow(() -> new GameOperationException(SESSION_NOT_FOUND));
    }

    /**
     * Pages saved sessions before loading the latest reputation for the IDs on that page.
     * The separate reads can observe different commits during active play.
     */
    Page<SessionWithReputation> listSessions(PageRequest request) {
        var page = sessions.findAll(request.withSort(SAVED_SESSION_ORDER));

        if (page.isEmpty()) {
            return page.map(session -> new SessionWithReputation(session, null));
        }

        var sessionIds = page.getContent().stream()
                .map(GameSession::getId)
                .toList();

        var latestBySession = observations.findLatestForSessions(sessionIds).stream()
                .collect(Collectors.toMap(ReputationObservation::getSessionId, Function.identity()));

        return page.map(session -> new SessionWithReputation(session, latestBySession.get(session.getId())));
    }

    record SessionWithReputation(GameSession session, ReputationObservation latestReputation) {}
}
