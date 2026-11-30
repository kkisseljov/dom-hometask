package dev.mugloar.backend.integration.mugloar;

import java.util.Objects;
import java.util.UUID;

public record GameApiSession(UUID sessionId, String playMode) {
    public GameApiSession {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(playMode, "playMode");
    }
}
