package dev.mugloar.backend.game.reputation;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/** Persists observations and retrieves one session's complete history in dispatch order. */
public interface ReputationObservationRepository extends JpaRepository<ReputationObservation, UUID> {

    List<ReputationObservation> findBySessionIdOrderByExchangeOrderAsc(UUID sessionId);
}
