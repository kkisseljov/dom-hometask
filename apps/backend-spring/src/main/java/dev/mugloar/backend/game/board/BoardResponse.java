package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.analytics.difficulty.MissionDifficulty;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

public record BoardResponse(UUID snapshotId, List<BoardMessage> messages) {

    public static BoardResponse from(BoardService.NoticeBoard board, List<MissionDifficulty> difficulties) {
        var estimates = new HashMap<String, BigDecimal>();
        for (MissionDifficulty difficulty : difficulties) {
            estimates.put(difficulty.label(), difficulty.estimatedProbability());
        }

        var messages = board.messages().stream()
                .map(ad -> BoardMessage.from(ad, estimates.get(ad.getDifficultyLabel())))
                .toList();

        return new BoardResponse(board.snapshotId(), messages);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record BoardMessage(
            String adId,
            String message,
            int reward,
            int expiresIn,
            String probability,
            BigDecimal estimatedProbability,
            Object encrypted
    ) {
        static BoardMessage from(BoardAd ad, BigDecimal estimatedProbability) {
            var extraFields = ad.getExtraFields();
            return new BoardMessage(
                    ad.getAdId(),
                    ad.getMessage(),
                    ad.getReward(),
                    ad.getExpiresIn(),
                    ad.getDifficultyLabel(),
                    estimatedProbability,
                    extraFields == null ? null : extraFields.get("encrypted")
            );
        }
    }
}
