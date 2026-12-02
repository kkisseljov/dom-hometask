import type { MissionDifficulty } from '../../src/features/analytics/missionDifficultyTypes';

export const missionDifficulties = [
    {
        label: 'Gamble',
        successCount: 2,
        failureCount: 3,
        unknownCount: 1,
        estimatedProbability: 0.125,
        calculatedAt: '2026-12-01T10:00:00Z',
    },
    {
        label: 'Impossible',
        successCount: 0,
        failureCount: 7,
        unknownCount: 4,
        estimatedProbability: 0,
        calculatedAt: '2026-12-01T10:00:00Z',
    },
    {
        label: 'Routine',
        successCount: 6,
        failureCount: 0,
        unknownCount: 2,
        estimatedProbability: 1,
        calculatedAt: '2026-12-01T10:00:00Z',
    },
    {
        label: 'Walk in the park',
        successCount: 0,
        failureCount: 0,
        unknownCount: 5,
        estimatedProbability: null,
        calculatedAt: '2026-12-01T10:00:00.123456Z',
    },
    {
        label: 'Zest',
        successCount: 1,
        failureCount: 7,
        unknownCount: 3,
        estimatedProbability: 0.125,
        calculatedAt: '2026-12-01T10:00:00Z',
    },
    {
        label: 'easy',
        successCount: 4,
        failureCount: 9,
        unknownCount: 0,
        estimatedProbability: 0.12501,
        calculatedAt: null,
    },
] satisfies MissionDifficulty[];
