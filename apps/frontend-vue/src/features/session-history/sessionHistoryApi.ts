import type { SavedSessionPage } from './sessionHistoryTypes';

const pageSize = 20;

export async function readSavedSessions(page: number): Promise<SavedSessionPage> {
    const url = new URL('/api/v1/games', window.location.origin);
    url.searchParams.set('page', String(page));
    url.searchParams.set('size', String(pageSize));

    const response = await fetch(url, { cache: 'no-store' });
    if (!response.ok) {
        throw new Error('Spring returned HTTP ' + response.status + '.');
    }

    return await response.json() as SavedSessionPage;
}
