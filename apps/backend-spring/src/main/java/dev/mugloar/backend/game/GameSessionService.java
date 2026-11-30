package dev.mugloar.backend.game;

import dev.mugloar.backend.game.history.GameSession;
import dev.mugloar.backend.game.history.GameSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.UUID;

import static dev.mugloar.backend.game.GameServiceException.Code.SESSION_CLOSED;
import static dev.mugloar.backend.game.GameServiceException.Code.SESSION_NOT_FOUND;

/**
 * Acquires session row locks and, for Buy, Solve, and investigation, tries the shared advisory lock
 * first. Callers supply a transaction that holds the locks until completion. Buy, Solve, and
 * snapshot capture also require an active session with an upstream game ID.
 */
@Service
@RequiredArgsConstructor
class GameSessionService {

    private final GameSessionRepository sessions;

    /** Requires a caller transaction. Both locks remain held until that transaction finishes. */
    GameSession lockForAction(UUID sessionId, GameServiceException.Code conflictCode) {
        return requireActive(lockActionSession(sessionId, conflictCode));
    }

    /** Requires a caller transaction. Acquires the advisory lock before the session row lock. */
    GameSession lockActionSession(UUID sessionId, GameServiceException.Code conflictCode) {
        if (!sessions.tryLockForAction(sessionId)) {
            throw new GameServiceException(conflictCode);
        }
        return lockSession(sessionId);
    }

    /** Requires a caller transaction to keep the row locked through snapshot capture. */
    GameSession lockActive(UUID sessionId) {
        return requireActive(lockSession(sessionId));
    }

    private GameSession lockSession(UUID sessionId) {
        return sessions.findForUpdate(sessionId)
                .orElseThrow(() -> new GameServiceException(SESSION_NOT_FOUND));
    }

    private GameSession requireActive(GameSession session) {
        if (!"ACTIVE".equals(session.getStatus()) || session.getGameId() == null) {
            throw new GameServiceException(SESSION_CLOSED);
        }
        return session;
    }
}
