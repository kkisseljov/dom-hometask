import { gamePath, requestGame } from '../gameApi';
import type { ReputationObservation } from './reputationTypes';

export function readReputationHistory(id: string, signal: AbortSignal): Promise<ReputationObservation[]> {
    const path = gamePath(id, 'reputation/history');

    return requestGame<ReputationObservation[]>(path, { signal, cache: 'no-store' }, 200);
}

export function investigateReputation(id: string, signal: AbortSignal): Promise<ReputationObservation> {
    const path = gamePath(id, 'investigate/reputation');

    return requestGame<ReputationObservation>(path, { method: 'POST', signal }, 200);
}
