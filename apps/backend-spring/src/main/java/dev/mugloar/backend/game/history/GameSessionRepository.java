package dev.mugloar.backend.game.history;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface GameSessionRepository extends JpaRepository<GameSession, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select session from GameSession session where session.id = :sessionId")
    Optional<GameSession> findForUpdate(@Param("sessionId") UUID sessionId);

    // Reject a concurrent Buy or Solve before waiting for the session row.
    @Query(value = """
            select pg_try_advisory_xact_lock(hashtextextended(cast(:sessionId as text), 0))
            """, nativeQuery = true)
    boolean tryLockForAction(@Param("sessionId") UUID sessionId);
}
