package dev.mugloar.backend.infrastructure.http;

import java.io.IOException;

public final class HttpBodyReadException extends IOException {
    private final int httpStatus;
    private final String contentType;

    public HttpBodyReadException(int httpStatus, String contentType, IOException cause) {
        super("Failed to read HTTP response body", cause);
        this.httpStatus = httpStatus;
        this.contentType = contentType;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String contentType() {
        return contentType;
    }
}
