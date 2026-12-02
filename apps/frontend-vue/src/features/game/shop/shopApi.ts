import { gamePath, requestGame } from '../gameApi';
import type { BuyResult, PurchaseAttempt, ShopSnapshot } from './shopTypes';

export function fetchShop(id: string, signal: AbortSignal): Promise<ShopSnapshot> {
    const path = gamePath(id, 'shop');

    return requestGame<ShopSnapshot>(path, { signal, cache: 'no-store' }, 200);
}

export function buyItem(
    id: string,
    itemId: string,
    shopSnapshotId: string,
    signal: AbortSignal,
): Promise<BuyResult> {
    const path = gamePath(id, 'shop/buy/' + encodeURIComponent(itemId));

    return requestGame<BuyResult>(path, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ shopSnapshotId }),
        signal,
    }, 200);
}

export async function readPurchaseHistory(id: string, signal: AbortSignal): Promise<PurchaseAttempt[]> {
    const path = gamePath(id, 'shop/history');
    const body = await requestGame<{ sessionId: string; attempts: PurchaseAttempt[] }>(
        path,
        { signal, cache: 'no-store' },
        200,
    );

    // Spring serializes UUIDs in lowercase, while saved links can use either case.
    const matchesSession = body.sessionId.toLowerCase() === id.toLowerCase();
    if (!matchesSession) {
        throw new Error('Spring returned invalid purchase history.');
    }

    return body.attempts;
}
