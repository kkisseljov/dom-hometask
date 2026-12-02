import type { MissionDifficulty } from './missionDifficultyTypes';

export async function readMissionDifficulties(signal: AbortSignal): Promise<MissionDifficulty[]> {
    const url = new URL('/api/v1/analytics/mission-difficulties', window.location.origin);
    const response = await fetch(url, { signal, cache: 'no-store' });
    if (response.status !== 200) {
        throw new Error('Spring returned HTTP ' + response.status + '.');
    }

    return await response.json() as MissionDifficulty[];
}
