package dev.mugloar.backend.integration.mugloar;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.mugloar.backend.infrastructure.http.HttpResponse;

record GameExchangeArchiveEntry(
        String event,
        @JsonUnwrapped ArchivedGameExchange exchange,
        @JsonUnwrapped HttpResponse response,
        @JsonUnwrapped FailedResponseHeaders failedResponseHeaders,
        @JsonInclude(JsonInclude.Include.NON_NULL) String errorType,
        String timestamp
) {
    record FailedResponseHeaders(int httpStatus, String contentType) {
    }
}
