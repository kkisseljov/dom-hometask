package dev.mugloar.backend.game;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.mugloar.backend.game.history.BoardAd;
import dev.mugloar.backend.game.history.BoardSnapshot;
import dev.mugloar.backend.game.history.GameStats;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class GameApiPayload {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> AD_FIELDS = new TypeReference<>() {};

    private GameApiPayload() {}

    static GameStats stats(JsonNode payload, GameStats previous) {
        int lives = integer(payload.path("lives"), "lives");
        if (lives < 0) {
            throw new IllegalArgumentException("Negative upstream lives");
        }

        JsonNode level = payload.path("level");
        Integer observedLevel = previous != null && level.isMissingNode()
                ? previous.getLevel()
                : Integer.valueOf(integer(level, "level"));
        return new GameStats(
                lives,
                integer(payload.path("gold"), "gold"),
                observedLevel,
                integer(payload.path("score"), "score"),
                integer(payload.path("highScore"), "highScore"),
                integer(payload.path("turn"), "turn")
        );
    }

    static List<BoardAd> ads(JsonNode payload, BoardSnapshot snapshot) {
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

    static String id(JsonNode payload, String field) {
        String id = text(payload, field);
        if (id.isBlank() || ".".equals(id) || "..".equals(id)) {
            throw new IllegalArgumentException("Invalid upstream " + field);
        }
        return id;
    }

    static String text(JsonNode payload, String field) {
        JsonNode value = payload.path(field);
        if (!value.isTextual() || value.textValue().indexOf(0) >= 0) {
            throw new IllegalArgumentException("Expected upstream text field " + field);
        }
        return value.textValue();
    }

    static boolean success(JsonNode payload) {
        JsonNode value = payload.path("success");
        if (!value.isBoolean()) {
            throw new IllegalArgumentException("Expected upstream boolean field success");
        }
        return value.booleanValue();
    }

    private static int reward(JsonNode value) {
        // Captures use integers and the API reference also allows a string reward.
        if (value.isTextual()) {
            return Integer.parseInt(value.textValue());
        }
        return integer(value, "reward");
    }

    private static int integer(JsonNode value, String field) {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException("Expected upstream integer field " + field);
        }
        return value.intValue();
    }
}
