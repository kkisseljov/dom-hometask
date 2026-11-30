import { gamePath, isGameSession, nullableStats, requestGame, type GameSession } from '../gameApi';

export interface ShopItem {
    id: string;
    name: string;
    cost: number;
    description: string;
}

export interface ShopSnapshot {
    shopSnapshotId: string;
    items: ShopItem[];
}

interface BuyResult extends GameSession {
    attemptId: string;
    shoppingSuccess: boolean;
}

interface PurchaseStats {
    gold: number | null;
    lives: number | null;
    level: number | null;
    turn: number | null;
}

export interface PurchaseAttempt {
    attemptId: string;
    shopSnapshotId: string;
    itemId: string;
    itemName: string;
    cost: number;
    shoppingSuccess: boolean | null;
    errorCode: string | null;
    before: PurchaseStats | null;
    after: PurchaseStats | null;
}

function isShopItem(item: Record<string, unknown> | null) {
    return typeof item?.id === 'string'
        && typeof item.name === 'string'
        && Number.isFinite(item.cost)
        && typeof item.description === 'string';
}

export async function fetchShop(id: string, signal: AbortSignal): Promise<ShopSnapshot> {
    const body = await requestGame(gamePath(id, 'shop'), { signal, cache: 'no-store' }, 200);
    const hasItems = Array.isArray(body?.items) && body.items.every(isShopItem);
    if (typeof body?.shopSnapshotId !== 'string' || !body.shopSnapshotId || !hasItems) {
        throw new Error('Spring returned invalid shop offers.');
    }
    return body;
}

export async function buyItem(
    id: string,
    itemId: string,
    shopSnapshotId: string,
    signal: AbortSignal,
): Promise<BuyResult> {
    const path = gamePath(id, 'shop/buy/' + encodeURIComponent(itemId));
    const body = await requestGame(path, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ shopSnapshotId }),
        signal,
    }, 200);

    if (!isGameSession(body) || typeof body.attemptId !== 'string'
        || typeof body.shoppingSuccess !== 'boolean') {
        throw new Error('Spring returned an invalid purchase result.');
    }
    return { ...body, attemptId: body.attemptId, shoppingSuccess: body.shoppingSuccess };
}

const purchaseStatFields = [
    'gold',
    'lives',
    'level',
    'turn',
];

function isPurchaseAttempt(attempt: Record<string, unknown> | null) {
    return typeof attempt?.attemptId === 'string'
        && typeof attempt.shopSnapshotId === 'string'
        && typeof attempt.itemId === 'string'
        && typeof attempt.itemName === 'string'
        && Number.isFinite(attempt.cost)
        && (attempt.shoppingSuccess === null || typeof attempt.shoppingSuccess === 'boolean')
        && (attempt.errorCode === null || typeof attempt.errorCode === 'string')
        && nullableStats(attempt.before, purchaseStatFields)
        && nullableStats(attempt.after, purchaseStatFields);
}

export async function readPurchaseHistory(id: string, signal: AbortSignal): Promise<PurchaseAttempt[]> {
    const body = await requestGame(gamePath(id, 'shop/history'), { signal, cache: 'no-store' }, 200);
    const hasAttempts = Array.isArray(body?.attempts) && body.attempts.every(isPurchaseAttempt);
    // Spring serializes UUIDs in lowercase, while saved links can use either case.
    const matchesSession = typeof body?.sessionId === 'string' && body.sessionId.toLowerCase() === id.toLowerCase();
    if (!matchesSession || !hasAttempts) {
        throw new Error('Spring returned invalid purchase history.');
    }
    return body.attempts;
}
