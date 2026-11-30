package dev.mugloar.backend.game;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.reputation.ReputationObservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Shared HTTP representation of a newly committed observation or a saved history entry. */
@JsonInclude(JsonInclude.Include.ALWAYS)
record ReputationResponse(
        UUID observationId,
        long exchangeOrder,
        Instant observedAt,
        Integer lastKnownTurn,
        BigDecimal people,
        BigDecimal state,
        BigDecimal underworld
) {
    static ReputationResponse from(ReputationObservation observation) {
        return new ReputationResponse(
                observation.getId(),
                observation.getExchangeOrder(),
                observation.getObservedAt(),
                observation.getLastKnownTurn(),
                observation.getPeople(),
                observation.getState(),
                observation.getUnderworld()
        );
    }
}
