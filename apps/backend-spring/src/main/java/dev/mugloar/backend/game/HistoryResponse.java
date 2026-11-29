package dev.mugloar.backend.game;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.history.GameStats;
import dev.mugloar.backend.game.history.SolveAttempt;

import java.util.List;
import java.util.UUID;

record HistoryResponse(UUID sessionId, List<HistoryAttempt> attempts) {

    static HistoryResponse from(UUID sessionId, List<SolveAttempt> attempts) {
        return new HistoryResponse(sessionId, attempts.stream().map(HistoryAttempt::from).toList());
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record HistoryAttempt(
            UUID attemptId,
            UUID snapshotId,
            String adId,
            String adMessage,
            int reward,
            Boolean success,
            String message,
            String errorCode,
            HistoryStats before,
            HistoryStats after
    ) {
        static HistoryAttempt from(SolveAttempt attempt) {
            var ad = attempt.getBoardAd();
            return new HistoryAttempt(
                    attempt.getId(),
                    ad.getSnapshot().getId(),
                    ad.getAdId(),
                    ad.getMessage(),
                    ad.getReward(),
                    attempt.getSuccess(),
                    attempt.getMessage(),
                    attempt.getErrorCode(),
                    HistoryStats.from(attempt.getBefore()),
                    HistoryStats.from(attempt.getAfter())
            );
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record HistoryStats(
            Integer turn,
            Integer score,
            Integer gold,
            Integer lives,
            Integer level
    ) {
        static HistoryStats from(GameStats stats) {
            if (stats == null) {
                return null;
            }
            return new HistoryStats(
                    stats.getTurn(),
                    stats.getScore(),
                    stats.getGold(),
                    stats.getLives(),
                    stats.getLevel()
            );
        }
    }
}
