package dev.mugloar.backend.game;

import java.util.List;
import java.util.UUID;

record ShopResponse(UUID shopSnapshotId, List<Item> items) {
    record Item(
            String id,
            String name,
            int cost,
            String description
    ) {}
}
