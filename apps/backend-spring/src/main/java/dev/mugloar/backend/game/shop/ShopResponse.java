package dev.mugloar.backend.game.shop;

import java.util.List;
import java.util.UUID;

public record ShopResponse(UUID shopSnapshotId, List<Item> items) {
    public record Item(
            String id,
            String name,
            int cost,
            String description
    ) {}
}
