package dev.mugloar.backend.game;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
record ErrorResponse(GameServiceException.Code code, String message, UUID attemptId) {

    static ErrorResponse from(GameServiceException failure) {
        return new ErrorResponse(failure.code(), failure.getMessage(), failure.attemptId());
    }
}
