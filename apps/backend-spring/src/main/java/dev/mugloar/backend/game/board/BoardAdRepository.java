package dev.mugloar.backend.game.board;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface BoardAdRepository extends JpaRepository<BoardAd, UUID> {

    Optional<BoardAd> findBySnapshotIdAndAdId(UUID snapshotId, String adId);

    @Query("""
            select ad from BoardAd ad
            join fetch ad.snapshot snapshot
            where snapshot.session.id = :sessionId
              and snapshot.session.currentBoardId = snapshot.id
              and snapshot.id = :snapshotId
              and ad.adId = :adId
            """)
    Optional<BoardAd> findSelected(
            @Param("sessionId") UUID sessionId,
            @Param("snapshotId") UUID snapshotId,
            @Param("adId") String adId
    );
}
