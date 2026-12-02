import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { describe, expect, it, vi } from 'vitest';
import { server } from '../../../../test/server';
import { openApp } from '../../../../test/support/openApp';
import type { SavedSession, SavedSessionPage } from '../../../features/session-history/sessionHistoryTypes';

const gamesUrl = 'http://localhost:5173/api/v1/games';
const zeroReputation = {
    observationId: '00000000-0000-4000-8000-000000000012',
    exchangeOrder: 6,
    observedAt: '2026-12-02T10:11:34Z',
    lastKnownTurn: 7,
    people: 0,
    state: 0,
    underworld: 0,
};
const manual: SavedSession = {
    sessionId: '00000000-0000-4000-8000-000000000001',
    playMode: 'MANUAL',
    profileVersion: null,
    status: 'ACTIVE',
    closeReason: null,
    lastResponseAt: '2026-12-02T10:12:34Z',
    closedAt: null,
    lives: 0,
    gold: 12,
    level: 2,
    score: 147,
    highScore: 205,
    turn: 8,
    latestReputation: zeroReputation,
};
const automated: SavedSession = {
    sessionId: '00000000-0000-4000-8000-000000000009',
    playMode: 'AUTOMATED',
    profileVersion: 'random-with-healing-v1',
    status: 'INTERRUPTED',
    closeReason: 'CLIENT_DISCONNECTED',
    lastResponseAt: '2026-12-02T10:01:47.123456Z',
    closedAt: '2026-12-02T10:02:13Z',
    lives: 1,
    gold: 23,
    level: 4,
    score: 389,
    highScore: 501,
    turn: 13,
    latestReputation: {
        ...zeroReputation,
        observationId: '00000000-0000-4000-8000-000000000013',
        people: 4.699999999999999,
        state: -4,
        underworld: 0,
    },
};
const missing: SavedSession = {
    sessionId: '00000000-0000-4000-8000-000000000003',
    playMode: 'MANUAL',
    profileVersion: null,
    status: 'ACTIVE',
    closeReason: null,
    lastResponseAt: null,
    closedAt: null,
    lives: null,
    gold: null,
    level: null,
    score: null,
    highScore: null,
    turn: null,
    latestReputation: null,
};
const firstPage: SavedSessionPage = {
    items: [ manual, automated ],
    page: 0,
    size: 20,
    totalElements: 21,
    totalPages: 2,
};
const finalPage: SavedSessionPage = { ...firstPage, page: 1, items: [ missing ] };

function pageUrl(page: number) {
    return gamesUrl + '?page=' + page + '&size=20';
}

function expectedCells(row: SavedSession) {
    const format = (value: string | null) => value?.slice(0, 19).replace('T', ' ');
    const reputation = row.latestReputation;
    const reputationText = reputation
                           ? [
                               reputation.people,
                               reputation.state,
                               reputation.underworld,
                           ].map((value) => value.toFixed(1)).join(' | ')
                           : '? | ? | ?';
    return [
        row.sessionId,
        row.playMode,
        row.profileVersion,
        row.lives,
        row.gold,
        row.level,
        row.score,
        row.turn,
        row.status,
        row.closeReason,
        format(row.closedAt),
        format(row.lastResponseAt),
        reputationText,
    ].map((value) => String(value ?? 'Not saved'));
}

type AppWrapper = Awaited<ReturnType<typeof openApp>>['wrapper'];

function expectRows(wrapper: AppWrapper, rows: SavedSession[]) {
    expect(wrapper.get('#saved-sessions-title').text()).toBe('Saved sessions');
    const actual = wrapper.findAll('tbody tr').map((row) => row.findAll('th, td').map((cell) => cell.text()));
    const expected = rows.map(expectedCells);
    expect(actual).toEqual(expected);
}

function expectBoundaries(wrapper: AppWrapper, previousDisabled: boolean, nextDisabled: boolean) {
    const [ previous, next ] = wrapper.findAll<HTMLButtonElement>('[aria-label="Saved session pagination"] button');
    expect(previous.element.disabled).toBe(previousDisabled);
    expect(next.element.disabled).toBe(nextDisabled);
}

function refreshButton(wrapper: AppWrapper) {
    return wrapper.get<HTMLButtonElement>('.history-actions button');
}

describe('saved session History', () => {
    it('opens from Home and pages forward and back in server order', async () => {
        const requests: string[] = [];
        const twoSavedPagesHandler = http.get(gamesUrl, ({ request }) => {
            requests.push(request.url);
            return HttpResponse.json(request.url === pageUrl(1) ? finalPage : firstPage);
        });
        server.use(twoSavedPagesHandler);

        // A short first page still has a next page according to Spring.
        const { wrapper } = await openApp('/');
        expect(requests).toEqual([]);
        await wrapper.get('nav a[href="/history"]').trigger('click');
        await vi.waitFor(() => expectRows(wrapper, firstPage.items));
        expect(wrapper.get('[role="region"]').attributes('tabindex')).toBe('0');
        const headers = wrapper.findAll('th[scope="col"]').map((header) => header.text());
        const expectedHeaders = [
            'Session ID',
            'Play mode',
            'Profile version',
            'Lives',
            'Gold',
            'Level',
            'Score',
            'Turn',
            'Status',
            'Close reason',
            'Closed (UTC)',
            'Last response (UTC)',
            'Reputation',
        ];
        expect(headers).toEqual(expectedHeaders);
        expect(wrapper.findAll('th[scope="row"]')).toHaveLength(2);
        const reputationHeader = wrapper.get('th[aria-describedby="reputation-order"]');
        expect(reputationHeader.text()).toBe('Reputation');
        expect(wrapper.get('#reputation-order').text()).toBe('Reputation order: People | State | Underworld');
        const [ manualRow, automatedRow ] = wrapper.findAll('tbody tr');
        expect(manualRow.get('td:last-child').text()).toBe('0.0 | 0.0 | 0.0');
        expect(automatedRow.get('td:last-child').text()).toBe('4.7 | -4.0 | 0.0');
        expectBoundaries(wrapper, true, false);

        // The last page displays explicit nulls and disables Next.
        const pagination = wrapper.get('[aria-label="Saved session pagination"]');
        await pagination.findAll('button')[1].trigger('click');
        await vi.waitFor(() => expectRows(wrapper, finalPage.items));
        expect(wrapper.get('tbody td:last-child').text()).toBe('? | ? | ?');
        expectBoundaries(wrapper, false, true);

        // Previous restores the same first-page order with a new GET.
        await pagination.findAll('button')[0].trigger('click');
        await vi.waitFor(() => expectRows(wrapper, firstPage.items));
        expectBoundaries(wrapper, true, false);
        expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(0) ]);
    });

    it('guards pending page actions and retries the failed page', async () => {
        const failNext = Promise.withResolvers<void>();
        const finishRetry = Promise.withResolvers<void>();
        const requests: string[] = [];
        const failedNextPageHandler = http.get(gamesUrl, async ({ request }) => {
            requests.push(request.url);
            if (requests.length === 1) {
                return HttpResponse.json(firstPage);
            }
            if (requests.length === 2) {
                await failNext.promise;
                return new HttpResponse(null, { status: 503 });
            }
            await finishRetry.promise;
            return HttpResponse.json(finalPage);
        });
        server.use(failedNextPageHandler);

        // Repeated clicks while Next is pending leave a single GET in flight.
        const { wrapper } = await openApp('/history');
        await vi.waitFor(() => expectRows(wrapper, firstPage.items));
        const [ previous, next ] = wrapper.get('[aria-label="Saved session pagination"]').findAll('button');
        await Promise.all([ next.trigger('click'), next.trigger('click'), previous.trigger('click') ]);
        await vi.waitFor(() => expect(requests).toEqual([ pageUrl(0), pageUrl(1) ]));
        expect(wrapper.get('[role="status"]').text()).toContain('Loading');
        expectBoundaries(wrapper, true, true);
        expect(refreshButton(wrapper).element.disabled).toBe(true);

        // Retry repeats page 1 and old rows are absent throughout recovery.
        failNext.resolve();
        await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toBe('Could not load saved sessions.'));
        expect(wrapper.find('table').exists()).toBe(false);
        const retry = wrapper.get('[role="alert"] + button');
        await Promise.all([ retry.trigger('click'), retry.trigger('click') ]);
        await vi.waitFor(() => expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(1) ]));
        expectBoundaries(wrapper, true, true);
        expect(wrapper.get('[role="status"]').text()).toContain('Loading');

        finishRetry.resolve();
        await vi.waitFor(() => expectRows(wrapper, finalPage.items));
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
        expectBoundaries(wrapper, false, true);
        expect(refreshButton(wrapper).element.disabled).toBe(false);
        expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(1) ]);
    });

    it('returns to an available page when totals shrink and the requested page is empty', async () => {
        const requests: string[] = [];
        const threePages = { ...firstPage, totalElements: 41, totalPages: 3 };
        const shrinkingHistoryHandler = http.get(gamesUrl, ({ request }) => {
            requests.push(request.url);
            if (requests.length === 1) {
                return HttpResponse.json(threePages);
            }
            if (request.url === pageUrl(1)) {
                return HttpResponse.json({ ...threePages, page: 1, items: [ missing ] });
            }
            const shrunkPage = { ...firstPage, totalElements: 2, totalPages: 1 };
            const result = request.url === pageUrl(2) ? { ...shrunkPage, page: 2, items: [] } : shrunkPage;
            return HttpResponse.json(result);
        });
        server.use(shrinkingHistoryHandler);

        // The last two pages disappear after the initial read of page one.
        const { wrapper } = await openApp('/history');
        await vi.waitFor(() => expectRows(wrapper, firstPage.items));
        const [ previous, next ] = wrapper.get('[aria-label="Saved session pagination"]').findAll('button');
        await next.trigger('click');
        await vi.waitFor(() => expectRows(wrapper, [ missing ]));
        await next.trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toBe('No saved sessions on this page.'));
        expectBoundaries(wrapper, false, true);

        // Refresh remains available for an empty page and repeats that page.
        expect(refreshButton(wrapper).element.disabled).toBe(false);
        await refreshButton(wrapper).trigger('click');
        await vi.waitFor(() => {
            expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(2), pageUrl(2) ]);
            expect(wrapper.get('[role="status"]').text()).toBe('No saved sessions on this page.');
        });

        // Previous jumps over page one and restores the last available page.
        await previous.trigger('click');
        await vi.waitFor(() => expectRows(wrapper, firstPage.items));
        expectBoundaries(wrapper, true, true);
        expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(2), pageUrl(2), pageUrl(0) ]);
    });

    it('refreshes page one in place and retries a failed refresh on that page', async () => {
        const releaseRefresh = Promise.withResolvers<void>();
        const requests: string[] = [];
        const refreshedRow = { ...missing, score: 612 };
        const refreshedPage = { ...finalPage, items: [ refreshedRow ] };
        const refreshCurrentPageHandler = http.get(gamesUrl, async ({ request }) => {
            requests.push(request.url);
            switch (requests.length) {
                case 1:
                    return HttpResponse.json(firstPage);
                case 2:
                    return HttpResponse.json(finalPage);
                case 3:
                    await releaseRefresh.promise;
                    return HttpResponse.json(refreshedPage);
                case 4:
                    return new HttpResponse(null, { status: 503 });
                default:
                    return HttpResponse.json(refreshedPage);
            }
        });
        server.use(refreshCurrentPageHandler);

        // Move to the final page before refreshing.
        const { wrapper } = await openApp('/history');
        await vi.waitFor(() => expectRows(wrapper, firstPage.items));
        const [ previous, next ] = wrapper.get('[aria-label="Saved session pagination"]').findAll('button');
        await next.trigger('click');
        await vi.waitFor(() => expectRows(wrapper, finalPage.items));

        // Refresh starts one read and keeps the controls disabled until it finishes.
        const refresh = refreshButton(wrapper);
        await Promise.all([ refresh.trigger('click'), refresh.trigger('click'), previous.trigger('click') ]);
        await vi.waitFor(() => expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(1) ]));
        expect(refresh.element.disabled).toBe(true);
        expectBoundaries(wrapper, true, true);
        expect(wrapper.get('[role="status"]').text()).toContain('Loading');
        releaseRefresh.resolve();
        await vi.waitFor(() => expectRows(wrapper, refreshedPage.items));
        expectBoundaries(wrapper, false, true);
        expect(wrapper.text()).toContain('Page 2 of 2');

        // A failed refresh hides its rows and Retry rereads page one.
        await refresh.trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toBe('Could not load saved sessions.'));
        expect(wrapper.find('table').exists()).toBe(false);
        await wrapper.get('[role="alert"] + button').trigger('click');
        await vi.waitFor(() => expectRows(wrapper, refreshedPage.items));
        expectBoundaries(wrapper, false, true);
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
        expect(requests).toEqual([ pageUrl(0), pageUrl(1), pageUrl(1), pageUrl(1), pageUrl(1) ]);
    });

    it.each([ 200, 503 ])('ignores an obsolete HTTP %i after reopening History', async (status) => {
        const releaseOld = Promise.withResolvers<void>();
        const requests: string[] = [];
        const deferredHistoryHandler = http.get(gamesUrl, async ({ request }) => {
            requests.push(request.url);
            if (requests.length === 1) {
                await releaseOld.promise;
                return HttpResponse.json(firstPage, { status });
            }
            return HttpResponse.json({ ...firstPage, items: [ missing ] });
        });
        server.use(deferredHistoryHandler);

        const fetchSpy = vi.spyOn(globalThis, 'fetch');
        const { router, wrapper } = await openApp('/history');
        await vi.waitFor(() => expect(requests).toEqual([ pageUrl(0) ]));
        const oldResponse = fetchSpy.mock.results[0].value;

        // A new History view finishes before the old response arrives.
        await router.push('/');
        await router.push('/history');
        await vi.waitFor(() => expectRows(wrapper, [ missing ]));
        releaseOld.resolve();
        expect((await oldResponse).status).toBe(status);
        await flushPromises();
        expectRows(wrapper, [ missing ]);
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
        expect(requests).toEqual([ pageUrl(0), pageUrl(0) ]);
    });
});
