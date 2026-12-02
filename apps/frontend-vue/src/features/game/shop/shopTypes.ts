import type { GameSession } from '../gameTypes';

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

export interface BuyResult extends GameSession {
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
