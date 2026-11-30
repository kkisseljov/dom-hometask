package dev.mugloar.backend.integration.mugloar;

public final class GameApiException extends RuntimeException {

    public enum FailureKind {
        REQUEST_ARCHIVE,
        OUTCOME_ARCHIVE,
        TRANSPORT,
        HTTP_STATUS,
        INVALID_RESPONSE
    }

    private final FailureKind kind;
    private final GameApiExchangeMetadata exchange;
    private final Integer httpStatus;

    GameApiException(
        FailureKind kind,
        GameApiExchangeMetadata exchange,
        Integer httpStatus,
        Throwable cause
    ) {
        super("Game API " + kind + (httpStatus == null ? "" : " (HTTP " + httpStatus + ")"), cause);
        this.kind = kind;
        this.exchange = exchange;
        this.httpStatus = httpStatus;
    }

    public FailureKind kind() {
        return kind;
    }

    /** Returns the exchange metadata, or null if the request archive write failed. */
    public GameApiExchangeMetadata exchange() {
        return exchange;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
