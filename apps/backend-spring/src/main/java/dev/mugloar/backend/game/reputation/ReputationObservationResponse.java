package dev.mugloar.backend.game.reputation;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Shared HTTP representation of a newly committed observation or a saved history entry. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ReputationObservationResponse(
        UUID observationId,
        long exchangeOrder,
        Instant observedAt,
        Integer lastKnownTurn,
        BigDecimal people,
        BigDecimal state,
        BigDecimal underworld
) {
    public static ReputationObservationResponse from(ReputationObservation observation) {
        return new ReputationObservationResponse(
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
