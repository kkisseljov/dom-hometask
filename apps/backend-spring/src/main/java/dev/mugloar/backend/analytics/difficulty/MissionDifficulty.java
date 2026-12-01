package dev.mugloar.backend.analytics.difficulty;

import java.math.BigDecimal;
import java.time.Instant;

public record MissionDifficulty(
        String label,
        long successCount,
        long failureCount,
        long unknownCount,
        BigDecimal estimatedProbability,
        Instant calculatedAt
) {
}
