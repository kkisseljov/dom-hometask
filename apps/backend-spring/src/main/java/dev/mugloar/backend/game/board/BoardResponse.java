package dev.mugloar.backend.game.board;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.UUID;

public record BoardResponse(UUID snapshotId, List<BoardMessage> messages) {

    public static BoardResponse from(BoardService.NoticeBoard board) {
        var messages = board.messages().stream()
                .map(BoardMessage::from).toList();

        return new BoardResponse(board.snapshotId(), messages);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record BoardMessage(
            String adId,
            String message,
            int reward,
            int expiresIn,
            String probability,
            Object encrypted
    ) {
        static BoardMessage from(BoardAd ad) {
            var extraFields = ad.getExtraFields();
            return new BoardMessage(
                    ad.getAdId(),
                    ad.getMessage(),
                    ad.getReward(),
                    ad.getExpiresIn(),
                    ad.getDifficultyLabel(),
                    extraFields == null ? null : extraFields.get("encrypted")
            );
        }
    }
}
