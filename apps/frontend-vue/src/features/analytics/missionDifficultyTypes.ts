export interface MissionDifficulty {
    label: string;
    successCount: number;
    failureCount: number;
    unknownCount: number;
    estimatedProbability: number | null;
    calculatedAt: string | null;
}
