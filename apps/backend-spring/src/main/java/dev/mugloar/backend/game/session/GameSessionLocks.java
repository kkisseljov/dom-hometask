package dev.mugloar.backend.game.session;

import dev.mugloar.backend.game.GameOperationException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

import static dev.mugloar.backend.game.GameOperationException.Code.SESSION_CLOSED;
import static dev.mugloar.backend.game.GameOperationException.Code.SESSION_NOT_FOUND;

/**
 * Acquires session row locks and, for Buy, Solve, and investigation, tries the shared advisory lock
 * first. Callers supply a transaction that holds the locks until completion. Buy, Solve, and
 * snapshot capture also require an active session with an upstream game ID.
 */
@Service
@RequiredArgsConstructor
public class GameSessionLocks {

    private final GameSessionRepository sessions;

    /** Requires a caller transaction. Both locks remain held until that transaction finishes. */
    public GameSession lockForAction(UUID sessionId, GameOperationException.Code conflictCode) {
        return requireActive(lockActionSession(sessionId, conflictCode));
    }

    /** Requires a caller transaction. Acquires the advisory lock before the session row lock. */
    public GameSession lockActionSession(UUID sessionId, GameOperationException.Code conflictCode) {
        if (!sessions.tryLockForAction(sessionId)) {
            throw new GameOperationException(conflictCode);
        }

        return lockSession(sessionId);
    }

    /** Requires a caller transaction to keep the row locked through snapshot capture. */
    public GameSession lockActive(UUID sessionId) {
        return requireActive(lockSession(sessionId));
    }

    private GameSession lockSession(UUID sessionId) {
        return sessions.findForUpdate(sessionId)
                .orElseThrow(() -> new GameOperationException(SESSION_NOT_FOUND));
    }

    private GameSession requireActive(GameSession session) {
        if (!"ACTIVE".equals(session.getStatus()) || session.getGameId() == null) {
            throw new GameOperationException(SESSION_CLOSED);
        }

        return session;
    }
}
