package dev.mugloar.backend.game.reputation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

/** Persists observations and reads them by dispatch order. */
public interface ReputationObservationRepository extends JpaRepository<ReputationObservation, UUID> {

    List<ReputationObservation> findBySessionIdOrderByExchangeOrderAsc(UUID sessionId);

    @Query("""
            select observation from ReputationObservation observation
            where observation.sessionId in :sessionIds
              and observation.exchangeOrder = (
                  select max(candidate.exchangeOrder) from ReputationObservation candidate
                  where candidate.sessionId = observation.sessionId
              )
            """)
    List<ReputationObservation> findLatestForSessions(@Param("sessionIds") List<UUID> sessionIds);
}
