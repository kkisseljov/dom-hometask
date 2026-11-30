package dev.mugloar.backend.game;

import dev.mugloar.backend.game.api.GameApiClient;
import dev.mugloar.backend.game.api.GameApiException;
import dev.mugloar.backend.game.api.GameApiExchangeMetadata;
import dev.mugloar.backend.game.api.GameApiResult;
import dev.mugloar.backend.game.api.GameApiSession;
import dev.mugloar.backend.game.history.BoardAd;
import dev.mugloar.backend.game.history.BoardAdRepository;
import dev.mugloar.backend.game.history.BoardSnapshot;
import dev.mugloar.backend.game.history.BoardSnapshotRepository;
import dev.mugloar.backend.game.history.GameSession;
import dev.mugloar.backend.game.history.GameSessionRepository;
import dev.mugloar.backend.game.history.GameStats;
import dev.mugloar.backend.game.history.SolveAttempt;
import dev.mugloar.backend.game.history.SolveAttemptRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.game.api.GameApiException.FailureKind.HTTP_STATUS;
import static dev.mugloar.backend.game.api.GameApiException.FailureKind.REQUEST_ARCHIVE;
import static dev.mugloar.backend.game.GameServiceException.Code.*;

/**
 * Starts manual games, captures notice boards, submits Solve attempts, and reads saved sessions
 * and solve history. Spring opens transactions at the public workflow methods, with read-only
 * transactions for the two saved-data reads.
 */
@Service
@RequiredArgsConstructor
public class GameService {

    private final GameApiClient client;
    private final GameSessionService sessionLocks;
    private final GameSessionRepository sessions;
    private final BoardSnapshotRepository snapshots;
    private final BoardAdRepository ads;
    private final SolveAttemptRepository attempts;

    public record NoticeBoard(UUID snapshotId, List<BoardAd> messages) {}

    public record SolveResult(GameSession session, SolveAttempt attempt) {}

    @Transactional
    public GameSession startManualGame() {
        var apiSession = new GameApiSession(UUID.randomUUID(), "MANUAL");
        GameSession session;
        try {
            GameApiResult result = client.start(apiSession);
            session = new GameSession(
                    apiSession.sessionId(),
                    GameApiPayload.id(result.payload(), "gameId"),
                    result.exchange().exchangeId(),
                    apiSession.playMode(),
                    null,
                    "ACTIVE",
                    null,
                    Instant.now(),
                    null,
                    GameApiPayload.stats(result.payload(), null),
                    null,
                    null
            );
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameServiceException(UPSTREAM_ERROR, null, failure);
        }
        return sessions.save(session);
    }

    @Transactional
    public NoticeBoard fetchBoard(UUID sessionId) {
        requireSessionId(sessionId);
        // Serialize board changes and solves through the transaction commit.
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
            messages = GameApiPayload.ads(result.payload(), snapshot);
        } catch (GameApiException | IllegalArgumentException failure) {
            throw new GameServiceException(UPSTREAM_ERROR, null, failure);
        }

        // Empty boards still have a snapshot and replace the previous selection.
        // Persist it before dirty checking writes the session's foreign key.
        snapshots.saveAndFlush(snapshot);
        ads.saveAll(messages);
        session.captureBoard(snapshot.getId(), snapshot.getCapturedAt());
        return new NoticeBoard(snapshot.getId(), messages);
    }

    // A recorded upstream failure commits before the transaction interceptor propagates the exception.
    @Transactional(noRollbackFor = GameServiceException.class)
    public SolveResult solve(UUID sessionId, UUID snapshotId, String adId) {
        requireSessionId(sessionId);
        if (snapshotId == null || adId == null || adId.isBlank()) {
            throw new GameServiceException(INVALID_REQUEST, "A snapshot and ad are required.");
        }

        GameSession session = sessionLocks.lockForAction(sessionId, SOLVE_IN_PROGRESS);
        GameStats before = session.getStats();
        if (before == null || before.getLives() == null || before.getLives() <= 0) {
            throw new GameServiceException(SESSION_CLOSED, "This game has no playable lives.");
        }

        BoardAd ad = resolveSelectedAd(sessionId, snapshotId, adId);
        GameApiResult result;
        try {
            // Legacy snapshots keep their local IDs. The archive always links to the Messages exchange.
            result = client.solve(
                    new GameApiSession(session.getId(), session.getPlayMode()),
                    session.getGameId(),
                    ad.getSnapshot().getExchangeId(),
                    adId
            );
        } catch (GameApiException failure) {
            if (failure.kind() == REQUEST_ARCHIVE) {
                throw new GameServiceException(UPSTREAM_ERROR, null, failure);
            }

            Integer httpStatus = failure.httpStatus();
            boolean upstreamNotFound = failure.kind() == HTTP_STATUS && Integer.valueOf(404).equals(httpStatus);
            var code = upstreamNotFound ? UPSTREAM_NOT_FOUND : UPSTREAM_ERROR;
            UUID attemptId = persistUnknownSolve(session, ad, failure.exchange(), httpStatus, code);
            throw new GameServiceException(code, attemptId, failure);
        }

        SolveAttempt attempt;
        try {
            attempt = new SolveAttempt(
                    UUID.randomUUID(),
                    ad,
                    result.exchange().exchangeId(),
                    result.exchange().dispatchOrder(),
                    GameApiPayload.success(result.payload()),
                    GameApiPayload.text(result.payload(), "message"),
                    null,
                    result.httpStatus(),
                    before,
                    GameApiPayload.stats(result.payload(), before)
            );
        } catch (IllegalArgumentException failure) {
            UUID attemptId = persistUnknownSolve(session, ad, result.exchange(), result.httpStatus(), UPSTREAM_ERROR);
            throw new GameServiceException(UPSTREAM_ERROR, attemptId, failure);
        }

        session.invalidateBoard();
        session.applyStats(attempt.getAfter(), Instant.now());
        return new SolveResult(session, attempts.save(attempt));
    }

    private BoardAd resolveSelectedAd(UUID sessionId, UUID snapshotId, String adId) {
        return snapshots.findCurrent(sessionId)
                .filter(snapshot -> snapshot.getId().equals(snapshotId))
                .flatMap(snapshot -> ads.findBySnapshotIdAndAdId(snapshot.getId(), adId))
                .orElseThrow(() -> new GameServiceException(STALE_SELECTION));
    }

    private UUID persistUnknownSolve(
            GameSession session,
            BoardAd ad,
            GameApiExchangeMetadata exchange,
            Integer httpStatus,
            GameServiceException.Code code
    ) {
        session.invalidateBoard();
        if (code == UPSTREAM_NOT_FOUND) {
            session.interrupt(code.name(), Instant.now());
        }

        var attempt = attempts.save(new SolveAttempt(
                UUID.randomUUID(),
                ad,
                exchange.exchangeId(),
                exchange.dispatchOrder(),
                null,
                null,
                code.name(),
                httpStatus,
                session.getStats(),
                null
        ));
        return attempt.getId();
    }

    @Transactional(readOnly = true)
    public GameSession readSession(UUID sessionId) {
        requireSessionId(sessionId);
        return sessions.findById(sessionId)
                .orElseThrow(() -> new GameServiceException(SESSION_NOT_FOUND));
    }

    @Transactional(readOnly = true)
    public List<SolveAttempt> readHistory(UUID sessionId) {
        requireSessionId(sessionId);
        sessions.findById(sessionId)
                .orElseThrow(() -> new GameServiceException(SESSION_NOT_FOUND));
        return attempts.findHistory(sessionId);
    }

    private static void requireSessionId(UUID sessionId) {
        if (sessionId == null) {
            throw new GameServiceException(INVALID_REQUEST, "A session ID is required.");
        }
    }


}
