import type { ReputationObservation } from '../../src/features/game/reputation/reputationTypes';
import type { PurchaseAttempt, ShopSnapshot } from '../../src/features/game/shop/shopTypes';
import { startedSession } from './gameResponses';

export const offers = {
    shopSnapshotId: '00000000-0000-4000-8000-000000000021',
    items: [ { id: 'pot/rare ?#%', name: 'Healing potion', cost: 50, description: 'Observed effect: +1 life.' } ],
} satisfies ShopSnapshot;

export const nextOffers = { ...offers, shopSnapshotId: '00000000-0000-4000-8000-000000000022' };
export const offer = offers.items[0];

export const boughtPotion = {
    ...startedSession,
    lives: 4,
    gold: 7,
    level: 2,
    turn: 5,
    score: 31,
    highScore: 44,
    attemptId: '00000000-0000-4000-8000-000000000023',
    shoppingSuccess: true,
};

export const purchase = {
    attemptId: boughtPotion.attemptId,
    shopSnapshotId: offers.shopSnapshotId,
    itemId: offer.id,
    itemName: offer.name,
    cost: offer.cost,
    shoppingSuccess: true,
    errorCode: null,
    before: { gold: 19, lives: 3, level: 1, turn: 2 },
    after: { gold: 7, lives: 4, level: 2, turn: 5 },
} satisfies PurchaseAttempt;

export const purchaseHistory: PurchaseAttempt[] = [
    purchase,
    { ...purchase, attemptId: 'rejected', shoppingSuccess: false },
    { ...purchase, attemptId: 'unknown', shoppingSuccess: null, after: null, errorCode: 'UPSTREAM_ERROR' },
    { ...purchase, attemptId: 'missing-gold', before: { ...purchase.before, gold: null } },
];

export const firstObservation = {
    observationId: '00000000-0000-4000-8000-000000000024',
    exchangeOrder: 1,
    observedAt: '2026-11-30T13:00:00Z',
    lastKnownTurn: null,
    people: 0.1,
    state: 0.4,
    underworld: -0.2,
} satisfies ReputationObservation;

export const secondObservation = {
    ...firstObservation,
    observationId: '00000000-0000-4000-8000-000000000025',
    exchangeOrder: 2,
    observedAt: '2026-11-30T12:00:00Z',
    people: 0.3,
    state: 0,
    underworld: -0.2,
};

export const thirdObservation = {
    ...secondObservation,
    observationId: '00000000-0000-4000-8000-000000000026',
    exchangeOrder: 3,
    people: -0.1,
    underworld: 0.15,
};
