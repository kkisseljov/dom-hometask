package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static dev.mugloar.backend.game.GameApiPayload.id;
import static dev.mugloar.backend.game.GameApiPayload.integer;
import static dev.mugloar.backend.game.GameApiPayload.text;

final class BoardAdPayload {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> AD_FIELDS = new TypeReference<>() {};

    private BoardAdPayload() {}

    static List<BoardAd> map(JsonNode payload, BoardSnapshot snapshot) {
        if (!payload.isArray()) {
            throw new IllegalArgumentException("Expected an upstream messages array");
        }

        var ads = new ArrayList<BoardAd>();
        var adIds = new HashSet<String>();
        for (JsonNode ad : payload) {
            String adId = id(ad, "adId");
            if (!adIds.add(adId)) {
                throw new IllegalArgumentException("Duplicate upstream ad ID");
            }

            Map<String, Object> extraFields = JSON.convertValue(ad, AD_FIELDS);
            extraFields.keySet().removeAll(List.of("adId", "message", "reward", "expiresIn", "probability"));
            JsonNode probability = ad.path("probability");
            ads.add(new BoardAd(
                    UUID.randomUUID(),
                    snapshot,
                    adId,
                    text(ad, "message"),
                    reward(ad.path("reward")),
                    integer(ad.path("expiresIn"), "expiresIn"),
                    probability.isMissingNode() || probability.isNull() ? null : text(ad, "probability"),
                    extraFields
            ));
        }
        return List.copyOf(ads);
    }

    private static int reward(JsonNode value) {
        // Captures use integers and the API reference also allows a string reward.
        if (value.isTextual()) {
            return Integer.parseInt(value.textValue());
        }
        return integer(value, "reward");
    }
}
