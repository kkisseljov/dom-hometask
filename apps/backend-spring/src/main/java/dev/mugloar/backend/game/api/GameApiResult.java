package dev.mugloar.backend.game.api;

import com.fasterxml.jackson.databind.JsonNode;

public record GameApiResult(GameApiExchangeMetadata exchange, int httpStatus, JsonNode payload) {}
