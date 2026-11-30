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

function isObservation(value: Record<string, unknown> | null): value is ReputationObservation & Record<string, unknown> {
    return typeof value?.observationId === 'string'
        && Number.isFinite(value.exchangeOrder)
        && typeof value.observedAt === 'string'
        && (value.lastKnownTurn === null || Number.isFinite(value.lastKnownTurn))
        && Number.isFinite(value.people)
        && Number.isFinite(value.state)
        && Number.isFinite(value.underworld);
}

export async function readReputationHistory(id: string, signal: AbortSignal): Promise<ReputationObservation[]> {
    const body = await requestGame(gamePath(id, 'reputation/history'), { signal, cache: 'no-store' }, 200);
    if (!Array.isArray(body) || !body.every(isObservation)) {
        throw new Error('Spring returned invalid reputation history.');
    }
    return body;
}

export async function investigateReputation(id: string, signal: AbortSignal): Promise<ReputationObservation> {
    const body = await requestGame(gamePath(id, 'investigate/reputation'), { method: 'POST', signal }, 200);
    if (!isObservation(body)) {
        throw new Error('Spring returned an invalid reputation observation.');
    }
    return body;
}
