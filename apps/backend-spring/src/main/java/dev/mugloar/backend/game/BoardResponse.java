package dev.mugloar.backend.game;

import com.fasterxml.jackson.annotation.JsonInclude;
import dev.mugloar.backend.game.history.BoardAd;

import java.util.List;
import java.util.UUID;

record BoardResponse(UUID snapshotId, List<BoardMessage> messages) {

    static BoardResponse from(GameService.NoticeBoard board) {
        var messages = board.messages().stream().map(BoardMessage::from).toList();
        return new BoardResponse(board.snapshotId(), messages);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record BoardMessage(
            String adId,
            String message,
            int reward,
            int expiresIn,
            String probability
    ) {
        static BoardMessage from(BoardAd ad) {
            return new BoardMessage(
                    ad.getAdId(),
                    ad.getMessage(),
                    ad.getReward(),
                    ad.getExpiresIn(),
                    ad.getDifficultyLabel()
            );
        }
    }
}
