export interface ReputationObservation {
    observationId: string;
    exchangeOrder: number;
    observedAt: string;
    lastKnownTurn: number | null;
    people: number;
    state: number;
    underworld: number;
}
