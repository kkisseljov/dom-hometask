package dev.mugloar.backend.analytics.difficulty;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;

@JsonInclude(JsonInclude.Include.ALWAYS)
record MissionDifficultyResponse(
        String label,
        long successCount,
        long failureCount,
        long unknownCount,
        BigDecimal estimatedProbability,
        @JsonFormat(shape = JsonFormat.Shape.STRING) Instant calculatedAt
) {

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
