package dev.mugloar.backend.game.http;

import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.infrastructure.http.binding.CanonicalUuidParser;

import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.INVALID_REQUEST;

/** Parses game request IDs and translates malformed input to the game HTTP error contract. */
public final class GameRequestIds {

    private GameRequestIds() {}

    public static UUID parseId(String value) {
        try {
            return CanonicalUuidParser.parse(value);
        } catch (IllegalArgumentException failure) {
            throw new GameOperationException(INVALID_REQUEST);
        }
    }
}
