package dev.mugloar.backend.game;

import dev.mugloar.backend.game.api.GameApiClient;
import dev.mugloar.backend.game.api.GameApiException;
import dev.mugloar.backend.game.api.GameApiSession;
import dev.mugloar.backend.game.history.GameSessionRepository;
import dev.mugloar.backend.game.reputation.ReputationObservation;
import dev.mugloar.backend.game.reputation.ReputationObservationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameServiceException.Code.ACTION_IN_PROGRESS;
import static dev.mugloar.backend.game.GameServiceException.Code.SESSION_CLOSED;
import static dev.mugloar.backend.game.GameServiceException.Code.SESSION_NOT_FOUND;
import static dev.mugloar.backend.game.GameServiceException.Code.UPSTREAM_ERROR;

/** Investigates reputation explicitly and reads committed observations in dispatch order. */
@Service
@RequiredArgsConstructor
class ReputationService {

    private final GameSessionService sessionLocks;
    private final GameSessionRepository sessions;
    private final GameApiClient client;
    private final ReputationObservationRepository observations;

    /**
     * Holds the shared action and session row locks through transaction completion.
     * Failed upstream calls save no observation. A later database failure leaves the archived exchange available.
     */
    @Transactional
    public ReputationObservation investigateReputation(UUID sessionId) {
        var session = sessionLocks.lockActionSession(sessionId, ACTION_IN_PROGRESS);
        if (session.getGameId() == null) {
            throw new GameServiceException(SESSION_CLOSED);
        }

        Integer turn = session.getStats() == null ? null : session.getStats().getTurn();
        ReputationObservation observation;
        try {
            var result = client.investigateReputation(
                    new GameApiSession(sessionId, session.getPlayMode()), session.getGameId());
            Instant observedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var payload = result.payload();
            observation = new ReputationObservation(
                    result.exchange().exchangeId(),
                    sessionId,
                    result.exchange().dispatchOrder(),
                    observedAt,
                    turn,
                    GameApiPayload.decimal(payload, "people"),
                    GameApiPayload.decimal(payload, "state"),
                    GameApiPayload.decimal(payload, "underworld")
            );
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameServiceException(UPSTREAM_ERROR, null, failure);
        }

        return observations.save(observation);
    }

    /** Reads saved observations in a read-only transaction for any known session. */
    @Transactional(readOnly = true)
    public List<ReputationObservation> readReputationHistory(UUID sessionId) {
        if (!sessions.existsById(sessionId)) {
            throw new GameServiceException(SESSION_NOT_FOUND);
        }
        return observations.findBySessionIdOrderByExchangeOrderAsc(sessionId);
    }
}
