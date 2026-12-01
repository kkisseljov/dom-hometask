export interface GameSession {
    sessionId: string;
    status: 'ACTIVE' | 'INTERRUPTED';
    closeReason: 'UPSTREAM_NOT_FOUND' | null;
    lives: number;
    gold: number;
    level: number;
    score: number;
    highScore: number;
    turn: number;
}

export type BoardSourceMarker = 1 | 2;

export interface BoardMessage {
    adId: string;
    message: string;
    reward: number;
    expiresIn: number;
    probability: string | null;
    encrypted?: BoardSourceMarker | null;
}

export interface BoardSnapshot {
    snapshotId: string;
    messages: BoardMessage[];
}

type BoardMessageResponse = Omit<BoardMessage, 'encrypted'> & { encrypted?: unknown };

export interface SolveResult extends GameSession {
    attemptId: string;
    success: boolean;
    message: string;
}

export interface HistoryStats {
    turn: number | null;
    score: number | null;
    gold: number | null;
    lives: number | null;
    level: number | null;
}

export interface SolveAttempt {
    attemptId: string;
    snapshotId: string;
    adId: string;
    adMessage: string;
    reward: number;
    success: boolean | null;
    message: string | null;
    errorCode: string | null;
    before: HistoryStats | null;
    after: HistoryStats | null;
}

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

export async function requestGame(path: string, options: RequestInit, expectedStatus: number) {
    const url = new URL('/api/v1/games/' + path, window.location.origin);
    const response = await fetch(url, options);
    const body = await response.json().catch(() => null);

    if (response.status !== expectedStatus) {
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

    return body;
}

export function isGameSession(body: Record<string, unknown> | null): body is GameSession & Record<string, unknown> {
    const hasSessionId = typeof body?.sessionId === 'string' && body.sessionId.length > 0;
    const hasLifecycle = body?.status === 'ACTIVE' || body?.status === 'INTERRUPTED';
    const hasCloseReason = body?.closeReason === null || body?.closeReason === 'UPSTREAM_NOT_FOUND';
    const statFields = [
        'lives',
        'gold',
        'level',
        'score',
        'highScore',
        'turn',
    ];
    const hasStats = statFields.every((field) => Number.isFinite(body?.[field]));
    return hasSessionId && hasLifecycle && hasCloseReason && hasStats;
}

async function requestSession(path: string, options: RequestInit, expectedStatus: number): Promise<GameSession> {
    const body = await requestGame(path, options, expectedStatus);
    if (!isGameSession(body)) {
        throw new Error('Spring returned an invalid game session.');
    }

    return body;
}

export function startGame() {
    return requestSession('start', { method: 'POST' }, 201);
}

export function readGameSession(sessionId: string, signal: AbortSignal) {
    return requestSession(encodeURIComponent(sessionId), { signal, cache: 'no-store' }, 200);
}

export function nullableStats(value: unknown, fields: string[]) {
    if (value === null) {
        return true;
    }
    const stats = value as Record<string, unknown> | undefined;
    return fields.every((field) => stats?.[field] === null || Number.isFinite(stats?.[field]));
}

const solveStatFields = [
    'turn',
    'score',
    'gold',
    'lives',
    'level',
];

function isSolveAttempt(attempt: Record<string, unknown> | null) {
    return typeof attempt?.attemptId === 'string'
        && typeof attempt.snapshotId === 'string'
        && typeof attempt.adId === 'string'
        && typeof attempt.adMessage === 'string'
        && Number.isFinite(attempt.reward)
        && (attempt.success === null || typeof attempt.success === 'boolean')
        && (attempt.message === null || typeof attempt.message === 'string')
        && (attempt.errorCode === null || typeof attempt.errorCode === 'string')
        && nullableStats(attempt.before, solveStatFields)
        && nullableStats(attempt.after, solveStatFields);
}

export async function readSolveHistory(sessionId: string, signal: AbortSignal): Promise<SolveAttempt[]> {
    const path = gamePath(sessionId, 'history');
    const body = await requestGame(path, { signal, cache: 'no-store' }, 200);
    const hasAttempts = Array.isArray(body?.attempts) && body.attempts.every(isSolveAttempt);
    if (typeof body?.sessionId !== 'string' || !hasAttempts) {
        throw new Error('Spring returned invalid solve history.');
    }

    return body.attempts;
}

function isBoardMessage(message: Record<string, unknown> | null) {
    return typeof message?.adId === 'string'
        && typeof message.message === 'string'
        && Number.isFinite(message.reward)
        && Number.isFinite(message.expiresIn)
        && (message.probability === null || typeof message.probability === 'string');
}

export async function fetchBoard(sessionId: string, signal: AbortSignal): Promise<BoardSnapshot> {
    const path = gamePath(sessionId, 'messages');
    const body = await requestGame(path, { signal, cache: 'no-store' }, 200);
    const hasSnapshot = typeof body?.snapshotId === 'string' && body.snapshotId.length > 0;
    const hasMessages = Array.isArray(body?.messages) && body.messages.every(isBoardMessage);
    if (!hasSnapshot || !hasMessages) {
        throw new Error('Spring returned an invalid notice board.');
    }

    const messages = body.messages.map((message: BoardMessageResponse) => ({
        ...message,
        encrypted: message.encrypted === 1 || message.encrypted === 2 ? message.encrypted : null,
    }));
    return { snapshotId: body.snapshotId, messages };
}

export async function solveAd(
    sessionId: string,
    adId: string,
    snapshotId: string,
    signal: AbortSignal,
): Promise<SolveResult> {
    const path = gamePath(sessionId, 'solve/' + encodeURIComponent(adId));
    const body = await requestGame(path, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ snapshotId }),
        signal,
    }, 200);

    if (!isGameSession(body) || typeof body.attemptId !== 'string'
        || typeof body.success !== 'boolean' || typeof body.message !== 'string') {
        throw new Error('Spring returned an invalid solve result.');
    }

    return { ...body, attemptId: body.attemptId, success: body.success, message: body.message };
}
