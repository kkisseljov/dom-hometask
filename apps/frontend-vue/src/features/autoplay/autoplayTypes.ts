export interface AutoplayStats {
    lives: number | null;
    gold: number | null;
    level: number | null;
    score: number | null;
    highScore: number | null;
    turn: number | null;
}

export interface AutoplaySummary {
    sessionId: string | null;
    profile: string;
    stopReason: string;
    stats: AutoplayStats | null;
    firstTargetTurn: number | null;
}
