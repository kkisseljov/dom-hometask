import { computed, ref, watch } from 'vue';
import {
    fetchBoard,
    GameApiError,
    readGameSession,
    solveAd,
} from './gameApi';
import type { BoardSnapshot, GameSession, SolveResult } from './gameTypes';
import { buyItem, fetchShop } from './shop/shopApi';
import type { ShopSnapshot } from './shop/shopTypes';
import { investigateReputation } from './reputation/reputationApi';
import type { ReputationObservation } from './reputation/reputationTypes';

const preDispatchBuyCodes = new Set([
                                        'ACTION_IN_PROGRESS',
                                        'INVALID_REQUEST',
                                        'SESSION_NOT_FOUND',
                                        'SESSION_CLOSED',
                                        'STALE_SELECTION',
                                        'UPSTREAM_ERROR',
                                    ]);

function errorMessage(failure: unknown, fallback: string) {
    return failure instanceof Error ? failure.message : fallback;
}

// The game layout owns this state across both child routes.
export function useGameSession(
    sessionId: () => string,
    onSolveRecorded: () => void,
    onPurchaseRecorded: () => void,
) {
    const session = ref<GameSession | null>(null);
    const previousStats = ref<GameSession | null>(null);
    const loading = ref(false);
    const error = ref('');
    const board = ref<BoardSnapshot | null>(null);
    const result = ref<SolveResult | null>(null);
    const pending = ref<'board' | 'solve' | 'shop' | 'buy' | 'investigate' | null>(null);
    const shop = ref<ShopSnapshot | null>(null);
    const shopError = ref('');
    const purchaseFeedback = ref('');
    const investigations = ref<ReputationObservation[]>([]);
    const investigationError = ref('');

    const closedBySpring = ref(false);
    const canPlay = computed(() => session.value?.status === 'ACTIVE' && !closedBySpring.value);
    const canSolve = computed(() => canPlay.value && (session.value?.lives ?? 0) > 0);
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
        shop.value = null;
        shopError.value = '';
        purchaseFeedback.value = '';
        investigations.value = [];
        investigationError.value = '';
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
        if (signal.aborted || !canPlay.value || pending.value) {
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
                    onSolveRecorded();
                }
            }
        } catch (failure) {
            if (!signal.aborted) {
                if (failure instanceof GameApiError && failure.attemptId) {
                    onSolveRecorded();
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
            await reconcileSession(id, signal, sessionClosed, error);
        }
    }

    async function reconcileSession(
        id: string,
        signal: AbortSignal,
        restoreEligibility: boolean,
        feedback: typeof error,
    ) {
        closedBySpring.value = true;
        try {
            const saved = await readGameSession(id, signal);
            if (!signal.aborted) {
                session.value = saved;
                previousStats.value = null;
                closedBySpring.value = !restoreEligibility;
            }
        } catch (failure) {
            if (!signal.aborted) {
                feedback.value += ' ' + errorMessage(failure, 'Could not refresh the saved game.');
            }
        }
    }

    async function loadShop() {
        const signal = routeSignal;
        if (signal.aborted || !canPlay.value || pending.value) {
            return;
        }

        pending.value = 'shop';
        shop.value = null;
        shopError.value = '';
        try {
            const snapshot = await fetchShop(sessionId(), signal);
            if (!signal.aborted) {
                shop.value = snapshot;
            }
        } catch (failure) {
            if (!signal.aborted) {
                shopError.value = errorMessage(failure, 'Could not load shop offers.');
            }
        } finally {
            if (!signal.aborted) {
                pending.value = null;
            }
        }
    }

    async function buy(itemId: string) {
        const signal = routeSignal;
        const snapshot = shop.value;
        const before = session.value;
        const itemIsOnOffer = snapshot?.items.some((item) => item.id === itemId);
        if (signal.aborted || !before || !canPlay.value || pending.value || !snapshot || !itemIsOnOffer) {
            return;
        }

        const id = sessionId();
        pending.value = 'buy';
        purchaseFeedback.value = '';
        shopError.value = '';
        try {
            const bought = await buyItem(
                id,
                itemId,
                snapshot.shopSnapshotId,
                signal,
            );
            if (!signal.aborted) {
                invalidatePurchaseSelections();
                previousStats.value = before;
                session.value = bought;
                purchaseFeedback.value = bought.shoppingSuccess ? 'Purchase succeeded.' : 'Purchase rejected.';
                onPurchaseRecorded();
            }
        } catch (failure) {
            if (!signal.aborted) {
                await recoverBuy(id, signal, failure);
            }
        } finally {
            if (!signal.aborted) {
                pending.value = null;
            }
        }
    }

    function invalidatePurchaseSelections() {
        board.value = null;
        shop.value = null;
    }

    async function recoverBuy(id: string, signal: AbortSignal, failure: unknown) {
        const apiError = failure instanceof GameApiError ? failure : null;
        const preDispatch = apiError && !apiError.attemptId && preDispatchBuyCodes.has(apiError.code);
        shopError.value = errorMessage(failure, 'Could not confirm the purchase.');
        if (!preDispatch) {
            invalidatePurchaseSelections();
            purchaseFeedback.value = 'Purchase outcome unknown.';
            if (apiError?.attemptId) {
                onPurchaseRecorded();
            }
        } else if (apiError.code === 'STALE_SELECTION') {
            shop.value = null;
            shopError.value += ' Load the shop again before buying.';
        } else if (apiError.code === 'SESSION_CLOSED') {
            await reconcileSession(id, signal, true, shopError);
        }
    }

    async function investigate() {
        const signal = routeSignal;
        if (signal.aborted || !session.value || pending.value) {
            return;
        }

        pending.value = 'investigate';
        investigationError.value = '';
        try {
            const observation = await investigateReputation(sessionId(), signal);
            if (!signal.aborted) {
                investigations.value.push(observation);
            }
        } catch (failure) {
            if (!signal.aborted) {
                investigationError.value = errorMessage(failure, 'Could not investigate reputation.');
            }
        } finally {
            if (!signal.aborted) {
                pending.value = null;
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
        canPlay,
        canSolve,
        loadBoard,
        solve,
        shop,
        shopError,
        purchaseFeedback,
        loadShop,
        buy,
        investigations,
        investigationError,
        investigate,
    };
}
