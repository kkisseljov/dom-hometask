import { gamePath, requestGame } from '../gameApi';

export interface ReputationObservation {
    observationId: string;
    exchangeOrder: number;
    observedAt: string;
    lastKnownTurn: number | null;
    people: number;
    state: number;
    underworld: number;
}

export function isReputationObservation(value: unknown): value is ReputationObservation {
    if (typeof value !== 'object' || value === null) {
        return false;
    }

    const observation = value as Record<string, unknown>;
    return typeof observation.observationId === 'string'
        && Number.isFinite(observation.exchangeOrder)
        && typeof observation.observedAt === 'string'
        && (observation.lastKnownTurn === null || Number.isFinite(observation.lastKnownTurn))
        && Number.isFinite(observation.people)
        && Number.isFinite(observation.state)
        && Number.isFinite(observation.underworld);
}

export async function readReputationHistory(id: string, signal: AbortSignal): Promise<ReputationObservation[]> {
    const body = await requestGame(gamePath(id, 'reputation/history'), { signal, cache: 'no-store' }, 200);
    if (!Array.isArray(body) || !body.every(isReputationObservation)) {
        throw new Error('Spring returned invalid reputation history.');
    }
    return body;
}

export async function investigateReputation(id: string, signal: AbortSignal): Promise<ReputationObservation> {
    const body = await requestGame(gamePath(id, 'investigate/reputation'), { method: 'POST', signal }, 200);
    if (!isReputationObservation(body)) {
        throw new Error('Spring returned an invalid reputation observation.');
    }
    return body;
}
