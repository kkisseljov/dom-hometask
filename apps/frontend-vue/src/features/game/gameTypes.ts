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
    estimatedProbability: number | null;
    encrypted?: BoardSourceMarker | null;
}

export interface BoardSnapshot {
    snapshotId: string;
    messages: BoardMessage[];
}

export type BoardMessageResponse = Omit<BoardMessage, 'encrypted' | 'estimatedProbability'> & {
    encrypted?: unknown;
    estimatedProbability?: unknown;
};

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
