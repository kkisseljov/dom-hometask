package dev.mugloar.backend.game;

import java.util.UUID;

/**
 * A classified game operation failure shared by HTTP handlers and automated play.
 */
public final class GameOperationException extends RuntimeException {

    public enum Code {
        INVALID_REQUEST("The game request is invalid."),
        SESSION_NOT_FOUND("Game session not found."),
        STALE_SELECTION("Refresh the notice board before solving this ad."),
        ACTION_IN_PROGRESS("A game action is already in progress."),
        SOLVE_IN_PROGRESS("A solve is already in progress."),
        SESSION_CLOSED("This game is closed."),
        UPSTREAM_NOT_FOUND("The game API could not find this game or ad. Start a new game to continue."),
        UPSTREAM_ERROR("The game API request failed or returned an unusable response.");

        private final String message;

        Code(String message) {
            this.message = message;
        }

        public String defaultMessage() {
            return message;
        }
    }

    private final Code code;
    private final UUID attemptId;

    public GameOperationException(Code code) {
        this(code, null, null);
    }

    public GameOperationException(Code code, String message) {
        this(code, message, null, null);
    }

    public GameOperationException(Code code, UUID attemptId, Throwable cause) {
        this(code, code.defaultMessage(), attemptId, cause);
    }

    private GameOperationException(
            Code code,
            String message,
            UUID attemptId,
            Throwable cause
    ) {
        super(message, cause);
        this.code = code;
        this.attemptId = attemptId;
    }

    public Code code() {
        return code;
    }

    /**
     * Returns the recorded attempt ID when a dispatched mutation has an unknown outcome.
     */
    public UUID attemptId() {
        return attemptId;
    }
}
