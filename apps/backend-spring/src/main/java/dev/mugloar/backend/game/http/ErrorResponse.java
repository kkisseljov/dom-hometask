package dev.mugloar.backend.game.http;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.GameOperationException;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ErrorResponse(GameOperationException.Code code, String message, UUID attemptId) {

    static ErrorResponse from(GameOperationException failure) {
        return new ErrorResponse(failure.code(), failure.getMessage(), failure.attemptId());
    }
}
