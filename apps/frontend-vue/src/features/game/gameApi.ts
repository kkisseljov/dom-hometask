import type {
    BoardMessage,
    BoardMessageResponse,
    BoardSnapshot,
    GameSession,
    SolveAttempt,
    SolveResult,
} from './gameTypes';

export class GameApiError extends Error {
    constructor(
        readonly status: number,
        readonly code: string,
        message: string,
        readonly attemptId?: string,
    ) {
        super(code + ' — ' + message);
    }
}

export function gamePath(sessionId: string, suffix: string) {
    return encodeURIComponent(sessionId) + '/' + suffix;
}

export async function requestGame<T>(path: string, options: RequestInit, expectedStatus: number): Promise<T> {
    const url = new URL('/api/v1/games/' + path, window.location.origin);
    const response = await fetch(url, options);

    if (response.status !== expectedStatus) {
        const body = await response.json().catch(() => null);

        if (typeof body?.code === 'string' && typeof body?.message === 'string') {
            throw new GameApiError(
                response.status,
                body.code,
                body.message,
                typeof body.attemptId === 'string' ? body.attemptId : undefined,
            );
        }
        throw new Error('Spring returned HTTP ' + response.status + '.');
    }

    return await response.json() as T;
}

export function startGame() {
    return requestGame<GameSession>('start', { method: 'POST' }, 201);
}

export function readGameSession(sessionId: string, signal: AbortSignal) {
    return requestGame<GameSession>(encodeURIComponent(sessionId), { signal, cache: 'no-store' }, 200);
}

export async function readSolveHistory(sessionId: string, signal: AbortSignal): Promise<SolveAttempt[]> {
    const path = gamePath(sessionId, 'history');
    const body = await requestGame<{ attempts: SolveAttempt[] }>(path, { signal, cache: 'no-store' }, 200);

    return body.attempts;
}

export async function fetchBoard(sessionId: string, signal: AbortSignal): Promise<BoardSnapshot> {
    const path = gamePath(sessionId, 'messages');
    const body = await requestGame<{ snapshotId: string; messages: BoardMessageResponse[] }>(
        path,
        { signal, cache: 'no-store' },
        200,
    );

    const messages = body.messages.map<BoardMessage>((message) => {
        const chance = message.estimatedProbability;
        const hasEstimate = typeof chance === 'number' && chance >= 0 && chance <= 1;

        return {
            ...message,
            estimatedProbability: hasEstimate ? chance : null,
            encrypted: message.encrypted === 1 || message.encrypted === 2 ? message.encrypted : null,
        };
    });

    return { snapshotId: body.snapshotId, messages };
}

export function solveAd(
    sessionId: string,
    adId: string,
    snapshotId: string,
    signal: AbortSignal,
): Promise<SolveResult> {
    const path = gamePath(sessionId, 'solve/' + encodeURIComponent(adId));

    return requestGame<SolveResult>(path, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ snapshotId }),
        signal,
    }, 200);
}
