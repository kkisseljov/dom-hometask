package dev.mugloar.backend.analytics.difficulty;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

/** Analytics response row with explicit nulls for unavailable estimates and calculation times. */
@JsonInclude(JsonInclude.Include.ALWAYS)
record MissionDifficultyResponse(
        String label,
        long successCount,
        long failureCount,
        long unknownCount,
        BigDecimal estimatedProbability,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant calculatedAt
) {

    /** Maps a saved row to its HTTP representation with the original decimal precision. */
    static MissionDifficultyResponse from(MissionDifficulty row) {
        return new MissionDifficultyResponse(
                row.label(),
                row.successCount(),
                row.failureCount(),
                row.unknownCount(),
                row.estimatedProbability(),
                row.calculatedAt()
        );
    }
}
