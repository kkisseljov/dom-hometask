package dev.mugloar.backend.integration.mugloar;

import com.fasterxml.jackson.databind.JsonNode;

public record GameApiResult(GameApiExchangeMetadata exchange, int httpStatus, JsonNode payload) {}
