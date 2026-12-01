export interface MissionDifficulty {
    label: string;
    successCount: number;
    failureCount: number;
    unknownCount: number;
    estimatedProbability: number | null;
    calculatedAt: string | null;
}

function isCalculationTime(value: unknown): boolean {
    if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/.test(value)) {
        return false;
    }

    const instant = new Date(value);
    return Number.isFinite(instant.getTime()) && instant.toISOString().slice(0, 19) === value.slice(0, 19);
}

function isMissionDifficulty(value: unknown): value is MissionDifficulty {
    if (typeof value !== 'object' || value === null) {
        return false;
    }

    const row = value as Record<string, unknown>;
    const counts = [ row.successCount, row.failureCount, row.unknownCount ];
    const hasCounts = counts.every((count) => typeof count === 'number' && Number.isInteger(count) && count >= 0);
    const estimate = row.estimatedProbability;
    const hasEstimate = estimate === null || (typeof estimate === 'number' && estimate >= 0 && estimate <= 1);
    const hasCalculationTime = row.calculatedAt === null || isCalculationTime(row.calculatedAt);
    return typeof row.label === 'string' && hasCounts && hasEstimate && hasCalculationTime;
}

export async function readMissionDifficulties(signal: AbortSignal): Promise<MissionDifficulty[]> {
    const url = new URL('/api/v1/analytics/mission-difficulties', window.location.origin);
    const response = await fetch(url, { signal, cache: 'no-store' });
    if (response.status !== 200) {
        throw new Error('Spring returned HTTP ' + response.status + '.');
    }

    const body: unknown = await response.json();
    if (!Array.isArray(body) || !body.every(isMissionDifficulty)) {
        throw new Error('Spring returned invalid mission difficulties.');
    }
    return body;
}
