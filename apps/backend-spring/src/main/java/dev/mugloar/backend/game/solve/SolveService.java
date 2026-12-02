package dev.mugloar.backend.game.solve;

import dev.mugloar.backend.game.board.BoardAd;
import dev.mugloar.backend.game.board.BoardAdRepository;
import dev.mugloar.backend.game.GameApiPayload;
import dev.mugloar.backend.game.GameOperationException;
import dev.mugloar.backend.game.session.GameSession;
import dev.mugloar.backend.game.session.GameSessionLocks;
import dev.mugloar.backend.game.session.GameSessionRepository;
import dev.mugloar.backend.game.session.GameStats;
import dev.mugloar.backend.integration.mugloar.GameApiException;
import dev.mugloar.backend.integration.mugloar.GameApiExchangeMetadata;
import dev.mugloar.backend.integration.mugloar.GameApiResult;
import dev.mugloar.backend.integration.mugloar.GameApiSession;
import dev.mugloar.backend.integration.mugloar.MugloarClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind.HTTP_STATUS;
import static dev.mugloar.backend.integration.mugloar.GameApiException.FailureKind.REQUEST_ARCHIVE;
import static dev.mugloar.backend.game.GameOperationException.Code.*;

/**
 * Submits Solve attempts and reads saved solve history. Spring opens
 * transactions at the public workflow methods, with a read-only transaction for saved history.
 */
@Service
@RequiredArgsConstructor
public class SolveService {

    private final MugloarClient client;
    private final GameSessionLocks sessionLocks;
    private final GameSessionRepository sessions;
    private final BoardAdRepository ads;
    private final SolveAttemptRepository attempts;

    public record SolveResult(GameSession session, SolveAttempt attempt) {}

    /**
     * Holds the advisory and session row locks through transaction completion. A dispatched
     * upstream failure commits its attempt before the exception reaches the controller.
     * A database rollback leaves any exchange already archived available for recovery.
     */
    @Transactional(noRollbackFor = GameOperationException.class)
    public SolveResult solve(UUID sessionId, UUID snapshotId, String adId) {
        requireSessionId(sessionId);
        if (snapshotId == null || adId == null || adId.isBlank()) {
            throw new GameOperationException(INVALID_REQUEST, "A snapshot and ad are required.");
        }

        GameSession session = sessionLocks.lockForAction(sessionId, SOLVE_IN_PROGRESS);
        GameStats before = session.getStats();
        if (before == null || before.getLives() == null || before.getLives() <= 0) {
            throw new GameOperationException(SESSION_CLOSED, "This game has no playable lives.");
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
                throw new GameOperationException(UPSTREAM_ERROR, null, failure);
            }

            Integer httpStatus = failure.httpStatus();
            boolean upstreamNotFound = failure.kind() == HTTP_STATUS && Integer.valueOf(404).equals(httpStatus);
            var code = upstreamNotFound ? UPSTREAM_NOT_FOUND : UPSTREAM_ERROR;
            UUID attemptId = persistUnknownSolve(session, ad, failure.exchange(), httpStatus, code);
            throw new GameOperationException(code, attemptId, failure);
        }

        SolveAttempt attempt;
        try {
            attempt = new SolveAttempt(
                    UUID.randomUUID(),
                    ad,
                    result.exchange().exchangeId(),
                    result.exchange().dispatchOrder(),
                    GameApiPayload.bool(result.payload(), "success"),
                    GameApiPayload.text(result.payload(), "message"),
                    null,
                    result.httpStatus(),
                    before,
                    GameApiPayload.stats(result.payload(), before)
            );
        } catch (IllegalArgumentException failure) {
            UUID attemptId = persistUnknownSolve(session, ad, result.exchange(), result.httpStatus(), UPSTREAM_ERROR);
            throw new GameOperationException(UPSTREAM_ERROR, attemptId, failure);
        }

        session.invalidateBoard();
        session.applyStats(attempt.getAfter(), Instant.now());
        return new SolveResult(session, attempts.save(attempt));
    }

    private BoardAd resolveSelectedAd(UUID sessionId, UUID snapshotId, String adId) {
        return ads.findSelected(sessionId, snapshotId, adId)
                .orElseThrow(() -> new GameOperationException(STALE_SELECTION));
    }

    private UUID persistUnknownSolve(
            GameSession session,
            BoardAd ad,
            GameApiExchangeMetadata exchange,
            Integer httpStatus,
            GameOperationException.Code code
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
    List<SolveAttempt> readSolveHistory(UUID sessionId) {
        requireSessionId(sessionId);
        sessions.findById(sessionId)
                .orElseThrow(() -> new GameOperationException(SESSION_NOT_FOUND));
        return attempts.findHistory(sessionId);
    }

    private static void requireSessionId(UUID sessionId) {
        if (sessionId == null) {
            throw new GameOperationException(INVALID_REQUEST, "A session ID is required.");
        }
    }
}
