package dev.mugloar.backend.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.mugloar.backend.game.session.GameStats;

/**
 * Reads game fields from Mugloar payloads and validates their JSON types before persistence.
 */
public final class GameApiPayload {

    private GameApiPayload() {
    }

    /**
     * Reads confirmed stats. A missing level on a later action preserves the previous level.
     */
    public static GameStats stats(JsonNode payload, GameStats previous) {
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

    public static String id(JsonNode payload, String field) {
        String id = text(payload, field);
        if (!isValidId(id)) {
            throw new IllegalArgumentException("Invalid upstream " + field);
        }
        return id;
    }

    /**
     * Checks an ID before it is used as a path segment or stored as text.
     */
    public static boolean isValidId(String id) {
        return !id.isBlank() && !".".equals(id) && !"..".equals(id) && id.indexOf(0) < 0;
    }

    public static String text(JsonNode payload, String field) {
        JsonNode value = payload.path(field);
        if (!value.isTextual() || value.textValue().indexOf(0) >= 0) {
            throw new IllegalArgumentException("Expected upstream text field " + field);
        }
        return value.textValue();
    }

    public static boolean bool(JsonNode payload, String field) {
        JsonNode value = payload.path(field);
        if (!value.isBoolean()) {
            throw new IllegalArgumentException("Expected upstream boolean field " + field);
        }
        return value.booleanValue();
    }

    public static int integer(JsonNode value, String field) {
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException("Expected upstream integer field " + field);
        }
        return value.intValue();
    }
}
