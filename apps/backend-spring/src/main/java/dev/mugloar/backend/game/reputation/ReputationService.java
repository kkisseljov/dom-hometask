package dev.mugloar.backend.game.reputation;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.ACTION_IN_PROGRESS;
import static dev.mugloar.backend.game.GameOperationException.Code.SESSION_CLOSED;
import static dev.mugloar.backend.game.GameOperationException.Code.SESSION_NOT_FOUND;
import static dev.mugloar.backend.game.GameOperationException.Code.UPSTREAM_ERROR;

/**
 * Investigates reputation explicitly and reads committed observations in dispatch order.
 */
@Service
@RequiredArgsConstructor
public class ReputationService {

    private final GameSessionLocks sessionLocks;
    private final GameSessionRepository sessions;
    private final MugloarClient client;
    private final ReputationObservationRepository observations;

    /**
     * Holds the shared action and session row locks through transaction completion.
     * Failed upstream calls save no observation. A later database failure leaves the archived exchange available.
     */
    @Transactional
    public ReputationObservation investigateReputation(UUID sessionId) {
        var session = sessionLocks.lockActionSession(sessionId, ACTION_IN_PROGRESS);

        if (session.getGameId() == null) {
            throw new GameOperationException(SESSION_CLOSED);
        }

        // Attribute the observation to the last locally confirmed turn before dispatch.
        Integer turn = session.getStats() == null ? null : session.getStats().getTurn();
        ReputationObservation observation;
        try {
            var result = client.investigateReputation(
                    new GameApiSession(sessionId, session.getPlayMode()),
                    session.getGameId()
            );

            Instant observedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var payload = result.payload();
            observation = new ReputationObservation(
                    result.exchange().exchangeId(),
                    sessionId,
                    result.exchange().dispatchOrder(),
                    observedAt,
                    turn,
                    decimal(payload, "people"),
                    decimal(payload, "state"),
                    decimal(payload, "underworld")
            );
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameOperationException(UPSTREAM_ERROR, null, failure);
        }

        return observations.save(observation);
    }

    /**
     * Reads saved observations in dispatch order for any known session.
     */
    @Transactional(readOnly = true)
    List<ReputationObservation> readReputationHistory(UUID sessionId) {
        if (!sessions.existsById(sessionId)) {
            throw new GameOperationException(SESSION_NOT_FOUND);
        }

        return observations.findBySessionIdOrderByExchangeOrderAsc(sessionId);
    }

    private static BigDecimal decimal(JsonNode payload, String field) {
        JsonNode value = payload.path(field);
        if (!value.isNumber()) {
            throw new IllegalArgumentException("Expected upstream numeric field " + field);
        }
        return value.decimalValue();
    }
}
