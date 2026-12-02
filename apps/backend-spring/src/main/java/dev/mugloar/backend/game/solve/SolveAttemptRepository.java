package dev.mugloar.backend.game.solve;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface SolveAttemptRepository extends JpaRepository<SolveAttempt, UUID> {

    //TODO Consider renaming and reworking JPA specifications, when more filters are needed
    @Query("""
            select attempt from SolveAttempt attempt
            join fetch attempt.boardAd ad
            join fetch ad.snapshot snapshot
            where snapshot.session.id = :sessionId
            order by attempt.exchangeOrder
            """)
    List<SolveAttempt> findHistory(@Param("sessionId") UUID sessionId);
}
