package dev.mugloar.backend.analytics.difficulty;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Saved outcome counts and estimate for one exact upstream difficulty label.
 * The estimate is null when no known outcomes contributed to it.
 * A null calculation time indicates that the row has not been calculated yet.
 */
public record MissionDifficulty(
        String label,
        long successCount,
        long failureCount,
        long unknownCount,
        BigDecimal estimatedProbability,
        Instant calculatedAt
) {
}
