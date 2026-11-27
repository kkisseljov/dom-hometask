package dev.mugloar.backend.game.history;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface BoardSnapshotRepository extends JpaRepository<BoardSnapshot, UUID> {

    @Query("""
            select snapshot from BoardSnapshot snapshot
            where snapshot.session.id = :sessionId and snapshot.session.currentBoardId = snapshot.id
            """)
    Optional<BoardSnapshot> findCurrent(@Param("sessionId") UUID sessionId);
}
