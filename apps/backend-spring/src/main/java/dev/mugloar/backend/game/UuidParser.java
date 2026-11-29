package dev.mugloar.backend.game;

import java.util.UUID;

final class UuidParser {

    private UuidParser() {}

    static UUID parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("A UUID is required.");
        }

        UUID id = UUID.fromString(value);
        // UUID.fromString also accepts abbreviated input such as 1-1-1-1-1.
        if (!id.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Expected a UUID in canonical form.");
        }
        return id;
    }
}
