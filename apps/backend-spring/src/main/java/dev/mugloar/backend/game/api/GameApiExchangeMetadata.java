package dev.mugloar.backend.game.api;

import java.util.UUID;

public record GameApiExchangeMetadata(UUID exchangeId, long dispatchOrder) {}
