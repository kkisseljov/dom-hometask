package dev.mugloar.backend.game.history;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BoardAdRepository extends JpaRepository<BoardAd, UUID> {

    Optional<BoardAd> findBySnapshotIdAndAdId(UUID snapshotId, String adId);
}
