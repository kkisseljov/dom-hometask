import { computed, ref, watch } from 'vue';
import {
    fetchBoard,
    GameApiError,
    readGameSession,
    solveAd,
    type BoardSnapshot,
    type GameSession,
    type SolveResult,
} from './gameApi';

function errorMessage(failure: unknown, fallback: string) {
    return failure instanceof Error ? failure.message : fallback;
}

/**
 * Owns the saved session, board snapshot, and solve feedback for the current game route.
 * Changing the route ID resets this state and reads the new saved session. Leaving the page
 * invalidates outstanding work.
 *
 * A shared pending guard makes board loads and solves mutually exclusive. canLoadBoard and
 * canSolve describe session eligibility. Each command also checks that its route is current
 * and the guard is idle. A solve additionally requires saved stats and an ad on the current snapshot.
 */
export function useGameSession(sessionId: () => string, onAttemptRecorded: () => void) {
    const session = ref<GameSession | null>(null);
    const previousStats = ref<GameSession | null>(null);
    const loading = ref(false);
    const error = ref('');
    const board = ref<BoardSnapshot | null>(null);
    const result = ref<SolveResult | null>(null);
    const pending = ref<'board' | 'solve' | null>(null);
    const closedBySpring = ref(false);
    const canLoadBoard = computed(() => session.value?.status === 'ACTIVE' && !closedBySpring.value);
    const canSolve = computed(() => canLoadBoard.value && (session.value?.lives ?? 0) > 0);
    let routeSignal: AbortSignal;

    // Reset synchronously so a command cannot pair a new route ID with the old route's state.
    watch(sessionId, async (id, _previous, onCleanup) => {
        const controller = new AbortController();
        routeSignal = controller.signal;
        // A request can still settle after abort. Each continuation checks its captured signal
        // so stale results, errors, and cleanup cannot change the new route's state.
        onCleanup(() => controller.abort());

        session.value = null;
        previousStats.value = null;
        board.value = null;
        result.value = null;
        pending.value = null;
        closedBySpring.value = false;
        error.value = '';
        loading.value = true;

        try {
            const saved = await readGameSession(id, controller.signal);
            if (!controller.signal.aborted) {
                session.value = saved;
            }
        } catch (failure) {
            if (!controller.signal.aborted) {
                error.value = errorMessage(failure, 'Could not load the saved game.');
            }
        } finally {
            if (!controller.signal.aborted) {
                loading.value = false;
            }
        }
    }, { immediate: true, flush: 'sync' });

    /**
     * Fetches a board on explicit request when the current session is eligible and idle.
     * Clears the old snapshot and error at dispatch. Stores the returned snapshot or exposes
     * the load error while keeping the saved stats and solve feedback visible.
     */
    async function loadBoard() {
        const signal = routeSignal;
        if (signal.aborted || !canLoadBoard.value || pending.value) {
            return;
        }

        pending.value = 'board';
        board.value = null;
        error.value = '';
        try {
            const snapshot = await fetchBoard(sessionId(), signal);
            if (!signal.aborted) {
                board.value = snapshot;
            }
        } catch (failure) {
            if (!signal.aborted) {
                error.value = errorMessage(failure, 'Could not load the notice board.');
            }
        } finally {
            if (!signal.aborted) {
                pending.value = null;
            }
        }
    }

    /**
     * Submits an ad from the current snapshot when the route is current, the session can solve,
     * and the shared pending guard is idle. Clears the board and prior solve feedback before
     * dispatch so the selection cannot be reused.
     *
     * On a confirmed result, previousStats holds the saved stats captured just before dispatch
     * and session holds the returned stats. Both successful and failed game outcomes update them.
     */
    async function solve(adId: string) {
        const signal = routeSignal;
        const snapshot = board.value;
        const before = session.value;
        const adIsOnBoard = snapshot?.messages.some((message) => message.adId === adId);
        if (signal.aborted || !before || !canSolve.value || pending.value || !snapshot || !adIsOnBoard) {
            return;
        }

        const id = sessionId();
        pending.value = 'solve';
        previousStats.value = null;
        board.value = null;
        result.value = null;
        error.value = '';
        try {
            const solved = await solveAd(
                id,
                adId,
                snapshot.snapshotId,
                signal,
            );
            if (!signal.aborted) {
                previousStats.value = before;
                result.value = solved;
                session.value = solved;
                if (solved.attemptId) {
                    onAttemptRecorded();
                }
            }
        } catch (failure) {
            if (!signal.aborted) {
                if (failure instanceof GameApiError && failure.attemptId) {
                    onAttemptRecorded();
                }
                await recoverSolve(id, signal, failure);
            }
        } finally {
            if (!signal.aborted) {
                pending.value = null;
            }
        }
    }

    /**
     * Handles a solve request failure while the originating route is current and the solve
     * still holds the pending guard. Exposes the error and prompts a fresh board for stale selections.
     * Unknown outcomes leave the saved stats and the cleared solve feedback as they are.
     *
     * SESSION_CLOSED and UPSTREAM_NOT_FOUND suspend board and solve actions while reading the
     * saved session. After a successful SESSION_CLOSED read, the returned session determines
     * eligibility as on direct entry. UPSTREAM_NOT_FOUND keeps actions closed. If the read fails,
     * the page keeps its existing stats and adds the read error.
     */
    async function recoverSolve(id: string, signal: AbortSignal, failure: unknown) {
        error.value = errorMessage(failure, 'Could not confirm the solve outcome.');
        if (!(failure instanceof GameApiError)) {
            return;
        }

        if (failure.code === 'STALE_SELECTION') {
            error.value += ' Load the board again before solving.';
        }
        const sessionClosed = failure.code === 'SESSION_CLOSED';
        if (sessionClosed || failure.code === 'UPSTREAM_NOT_FOUND') {
            closedBySpring.value = true;
            try {
                const saved = await readGameSession(id, signal);
                if (!signal.aborted) {
                    session.value = saved;
                    closedBySpring.value = !sessionClosed;
                }
            } catch (refreshFailure) {
                if (!signal.aborted) {
                    error.value += ' ' + errorMessage(refreshFailure, 'Could not refresh the saved game.');
                }
            }
        }
    }

    return {
        session,
        previousStats,
        loading,
        error,
        board,
        result,
        pending,
        canLoadBoard,
        canSolve,
        loadBoard,
        solve,
    };
}
