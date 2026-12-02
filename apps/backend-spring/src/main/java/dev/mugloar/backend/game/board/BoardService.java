package dev.mugloar.backend.game.board;

import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.INVALID_REQUEST;
import static dev.mugloar.backend.game.GameOperationException.Code.UPSTREAM_ERROR;

/**
 * Captures a Messages response as the session's current notice board.
 */
@Service
@RequiredArgsConstructor
public class BoardService {

    private final MugloarClient client;
    private final GameSessionLocks sessionLocks;
    private final BoardSnapshotRepository snapshots;
    private final BoardAdRepository ads;

    /**
     * Pairs the exact saved snapshot ID with its ads, including the case of an empty board.
     */
    public record NoticeBoard(UUID snapshotId, List<BoardAd> messages) {
    }

    /**
     * Captures and selects a board in one transaction. The session row lock stays held until
     * completion to serialize selection changes with Solve. A failed capture keeps the previous
     * selection. Any upstream exchange already archived survives a database rollback.
     */
    @Transactional
    public NoticeBoard captureBoard(UUID sessionId) {
        if (sessionId == null) {
            throw new GameOperationException(INVALID_REQUEST, "A session ID is required.");
        }

        GameSession session = sessionLocks.lockActive(sessionId);

        BoardSnapshot snapshot;
        List<BoardAd> messages;
        try {
            GameApiResult result = client.messages(
                    new GameApiSession(session.getId(), session.getPlayMode()),
                    session.getGameId()
            );

            UUID exchangeId = result.exchange().exchangeId();
            GameStats stats = session.getStats();
            snapshot = new BoardSnapshot(
                    exchangeId,
                    session,
                    Instant.now(),
                    stats == null ? null : stats.getTurn(),
                    exchangeId,
                    result.exchange().dispatchOrder(),
                    stats == null ? null : stats.getLevel()
            );

            messages = BoardAdPayload.map(result.payload(), snapshot);
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameOperationException(UPSTREAM_ERROR, null, failure);
        }

        // Empty boards still have a snapshot and replace the previous selection.
        // Persist it before dirty checking writes the session's foreign key.
        snapshots.saveAndFlush(snapshot);
        ads.saveAll(messages);
        session.captureBoard(snapshot.getId(), snapshot.getCapturedAt());

        return new NoticeBoard(snapshot.getId(), messages);
    }
}
