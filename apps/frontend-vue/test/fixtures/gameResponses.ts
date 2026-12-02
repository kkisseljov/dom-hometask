import type { BoardSnapshot, GameSession, SolveAttempt, SolveResult } from '../../src/features/game/gameTypes';

export const startedSession = {
    sessionId: '00000000-0000-4000-8000-000000000001',
    status: 'ACTIVE',
    closeReason: null,
    lives: 3,
    gold: 0,
    level: 0,
    score: 0,
    highScore: 0,
    turn: 0,
} satisfies GameSession;

export const savedSession = {
    sessionId: startedSession.sessionId,
    status: 'INTERRUPTED',
    closeReason: 'UPSTREAM_NOT_FOUND',
    lives: 2,
    gold: 17,
    level: 1,
    score: 42,
    highScore: 58,
    turn: 3,
} satisfies GameSession;

export const otherSession = {
    ...startedSession,
    sessionId: '00000000-0000-4000-8000-000000000002',
    score: 81,
    highScore: 81,
} satisfies GameSession;

export const invalidRequest = {
    code: 'INVALID_REQUEST',
    message: 'The game request is invalid.',
};

export const sessionNotFound = {
    code: 'SESSION_NOT_FOUND',
    message: 'Game session not found.',
};

export const upstreamError = {
    code: 'UPSTREAM_ERROR',
    message: 'The game API request failed or returned an unusable response.',
};

export const estimatedBoardAd = {
    adId: 'ad/with ?#%',
    message: 'Help a neighbor settle a dispute over a pot',
    reward: 9,
    expiresIn: 7,
    probability: 'Walk in the park',
    estimatedProbability: 0.775,
};

export const boardSnapshot = {
    snapshotId: '00000000-0000-4000-8000-000000000011',
    messages: [
        estimatedBoardAd,
        {
            adId: 'ad-2',
            message: 'Find a lost dragon',
            reward: 13,
            expiresIn: 5,
            probability: null,
            estimatedProbability: null,
        },
    ],
} satisfies BoardSnapshot;

export const nextBoardSnapshot = {
    ...boardSnapshot,
    snapshotId: '00000000-0000-4000-8000-000000000012',
};

export const base64SourceAd = { ...estimatedBoardAd, encrypted: 1 } as const;
export const rot13SourceAd = {
    adId: 'rot13-ad',
    message: 'Escort the glassmaker and a wagon of fragile supplies through the mountain pass',
    reward: 18,
    expiresIn: 6,
    probability: 'Quite likely',
    estimatedProbability: 0,
    encrypted: 2,
} as const;
export const nullSourceAd = { ...boardSnapshot.messages[1], encrypted: null };
export const omittedSourceAd = {
    adId: 'ordinary-ad',
    message: 'Deliver supplies to the valley',
    reward: 4,
    expiresIn: 3,
    probability: 'A piece of cake',
    estimatedProbability: null,
};
export const unsupportedSourceAd = {
    ...base64SourceAd,
    adId: 'raw/marker+%2F',
    encrypted: '1',
    estimatedProbability: undefined,
};

export const mixedSourceBoard = {
    snapshotId: '00000000-0000-4000-8000-000000000016',
    messages: [
        base64SourceAd,
        rot13SourceAd,
        nullSourceAd,
        omittedSourceAd,
    ],
} satisfies BoardSnapshot;

export const unsupportedSourceBoard = {
    snapshotId: '00000000-0000-4000-8000-000000000017',
    messages: [ unsupportedSourceAd, rot13SourceAd ],
};

export const solvedAd = {
    ...startedSession,
    attemptId: '00000000-0000-4000-8000-000000000013',
    success: true,
    message: 'You successfully solved the mission!',
    gold: 9,
    score: 9,
    turn: 2,
} satisfies SolveResult;

export const lostLastLife = {
    ...solvedAd,
    success: false,
    message: 'The mission failed and you lost your last life.',
    lives: 0,
    gold: 0,
    score: 0,
} satisfies SolveResult;

export const staleSelection = {
    code: 'STALE_SELECTION',
    message: 'The selected ad is no longer on the current board.',
};

export const solveInProgress = {
    code: 'SOLVE_IN_PROGRESS',
    message: 'A solve is already in progress.',
};

export const sessionClosed = {
    code: 'SESSION_CLOSED',
    message: 'This session is closed.',
};

export const upstreamNotFound = {
    code: 'UPSTREAM_NOT_FOUND',
    message: 'The game API could not find this game or ad. Start a new game to continue.',
    attemptId: solvedAd.attemptId,
};

export const unknownSolveOutcome = {
    ...upstreamError,
    attemptId: solvedAd.attemptId,
};

export const successfulAttempt = {
    attemptId: solvedAd.attemptId,
    snapshotId: boardSnapshot.snapshotId,
    adId: boardSnapshot.messages[0].adId,
    adMessage: boardSnapshot.messages[0].message,
    reward: 9,
    success: true,
    message: solvedAd.message,
    errorCode: null,
    before: {
        turn: 0,
        score: 21,
        gold: 12,
        lives: 3,
        level: 1,
    },
    after: {
        turn: 4,
        score: 30,
        gold: 18,
        lives: 3,
        level: 2,
    },
} satisfies SolveAttempt;

export const lostAttempt = {
    ...successfulAttempt,
    attemptId: '00000000-0000-4000-8000-000000000015',
    adId: 'ad-2',
    adMessage: 'Find a lost dragon near the abandoned watchtower before the traveling merchants leave town.',
    reward: 13,
    success: false,
    message: lostLastLife.message,
    after: { ...successfulAttempt.after, lives: 0 },
} satisfies SolveAttempt;

export const unknownAttempt = {
    ...successfulAttempt,
    attemptId: '00000000-0000-4000-8000-000000000014',
    adId: 'ad-3',
    adMessage: 'Deliver supplies to the far side of the valley',
    reward: 0,
    success: null,
    message: null,
    errorCode: upstreamError.code,
    before: { ...successfulAttempt.before, level: null },
    after: null,
} satisfies SolveAttempt;
