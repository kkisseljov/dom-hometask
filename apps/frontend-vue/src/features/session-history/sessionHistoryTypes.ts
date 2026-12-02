import type { ReputationObservation } from '../game/reputation/reputationTypes';

export interface SavedSession {
    sessionId: string;
    playMode: 'MANUAL' | 'AUTOMATED';
    profileVersion: string | null;
    status: 'ACTIVE' | 'INTERRUPTED';
    closeReason: string | null;
    lastResponseAt: string | null;
    closedAt: string | null;
    lives: number | null;
    gold: number | null;
    level: number | null;
    score: number | null;
    highScore: number | null;
    turn: number | null;
    latestReputation: ReputationObservation | null;
}

export interface SavedSessionPage {
    items: SavedSession[];
    page: number;
    size: number;
    totalElements: number;
    totalPages: number;
}
