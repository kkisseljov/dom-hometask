package dev.mugloar.backend.game.shop;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ShopSnapshotRepository extends JpaRepository<ShopSnapshot, UUID> {

}
