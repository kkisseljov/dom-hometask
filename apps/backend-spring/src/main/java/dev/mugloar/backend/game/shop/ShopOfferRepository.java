package dev.mugloar.backend.game.shop;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ShopOfferRepository extends JpaRepository<ShopOffer, UUID> {
    Optional<ShopOffer> findBySnapshotIdAndItemId(UUID snapshotId, String itemId);
}
