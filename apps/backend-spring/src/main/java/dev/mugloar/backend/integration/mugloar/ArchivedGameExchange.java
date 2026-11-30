package dev.mugloar.backend.integration.mugloar;

import java.util.UUID;

record ArchivedGameExchange(
    UUID sessionId,
    UUID exchangeId,
    long exchangeOrder,
    String playMode,
    String operation,
    String method,
    String path,
    String gameId,
    UUID snapshotId
) {}
