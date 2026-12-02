package dev.mugloar.backend.game.shop;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameApiPayload.id;
import static dev.mugloar.backend.game.GameApiPayload.integer;
import static dev.mugloar.backend.game.GameApiPayload.text;

final class ShopPayload {

    private ShopPayload() {}

    static List<ShopOffer> offers(JsonNode payload, UUID sessionId, UUID snapshotId) {
        if (!payload.isArray()) {
            throw new IllegalArgumentException("Expected an upstream shop array");
        }

        var offers = new ArrayList<ShopOffer>();
        var itemIds = new HashSet<String>();

        for (JsonNode item : payload) {
            String itemId = id(item, "id");
            if (!itemIds.add(itemId)) {
                throw new IllegalArgumentException("Duplicate upstream item ID");
            }

            offers.add(new ShopOffer(
                    UUID.randomUUID(),
                    snapshotId,
                    sessionId,
                    itemId,
                    text(item, "name"),
                    integer(item.path("cost"), "cost")
            ));
        }

        return offers;
    }
}
