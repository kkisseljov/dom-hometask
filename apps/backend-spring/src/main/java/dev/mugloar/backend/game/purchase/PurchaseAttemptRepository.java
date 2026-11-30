package dev.mugloar.backend.game.purchase;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface PurchaseAttemptRepository extends JpaRepository<PurchaseAttempt, UUID> {
    @Query("""
            select attempt from PurchaseAttempt attempt join fetch attempt.offer
            where attempt.sessionId = :sessionId order by attempt.exchangeOrder
            """)
    List<PurchaseAttempt> findHistory(UUID sessionId);
}
