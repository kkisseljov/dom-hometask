import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    invalidRequest,
    otherSession,
    savedSession,
    sessionNotFound,
    startedSession,
    upstreamError,
} from '../../test/fixtures/gameResponses';
import { server } from '../../test/server';
import { emptyHistoryHandler } from '../../test/support/gameHandlers';
import { openApp } from '../../test/support/openApp';

const gamesUrl = 'http://localhost:5173/api/v1/games';
const savedPath = '/games/' + savedSession.sessionId;
const otherPath = '/games/' + otherSession.sessionId;

beforeEach(() => {
    server.use(emptyHistoryHandler);
});

function startedResponse() {
    return HttpResponse.json(startedSession, {
        status: 201,
        headers: { Location: '/api/v1/games/' + startedSession.sessionId },
    });
}

describe('shared navigation', () => {
    it('reads History on navigation and direct entry and keeps Home request-free', async () => {
        const historyRequests: string[] = [];
        const emptySavedPage = {
            items: [],
            page: 0,
            size: 20,
            totalElements: 0,
            totalPages: 0,
        };
        const emptySavedSessionsHandler = http.get(gamesUrl, ({ request }) => {
            historyRequests.push(request.url);
            return HttpResponse.json(emptySavedPage);
        });
        server.use(emptySavedSessionsHandler);
        const fetchSpy = vi.spyOn(globalThis, 'fetch');

        // Verify the shared navigation and follow History back to Home.
        const { router, wrapper } = await openApp('/');
        const links = wrapper.findAll('nav a').map((link) => [ link.text(), link.attributes('href') ]);
        const expectedLinks = [
            [ 'Home', '/' ],
            [ 'History', '/history' ],
            [ 'Analytics', '/analytics' ],
        ];
        expect(links).toEqual(expectedLinks);
        expect(wrapper.get('nav a[aria-current="page"]').text()).toBe('Home');
        expect(fetchSpy).not.toHaveBeenCalled();
        await wrapper.get('nav a[href="/history"]').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toBe('No sessions have been saved.'));
        expect(wrapper.find('table').exists()).toBe(false);
        expect(wrapper.findAll('[aria-label="Saved session pagination"] button[disabled]')).toHaveLength(2);
        expect(router.currentRoute.value.path).toBe('/history');
        expect(wrapper.get('nav a[aria-current="page"]').text()).toBe('History');
        await wrapper.get('nav a[href="/"]').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('h1').text()).toBe('Dragons of Mugloar'));

        // Direct entry and a fresh mount at the same URL each read page zero.
        const directHistory = await openApp('/history');
        await vi.waitFor(() => expect(directHistory.wrapper.text()).toContain('No sessions have been saved.'));
        directHistory.wrapper.unmount();
        const reloaded = await openApp('/history');
        await vi.waitFor(() => expect(reloaded.wrapper.text()).toContain('No sessions have been saved.'));
        const initialUrl = gamesUrl + '?page=0&size=20';
        expect(historyRequests).toEqual([ initialUrl, initialUrl, initialUrl ]);
        expect(fetchSpy).toHaveBeenCalledTimes(3);
    });
});

describe('saved game routes', () => {
    it('opens home without a request and starts once with a bodyless POST', async () => {
        const startGate = Promise.withResolvers<void>();
        const requestBodies: (string | null)[] = [];
        let reads = 0;
        const activeSavedSession = { ...savedSession, status: startedSession.status, closeReason: null };
        server.use(
            http.post(gamesUrl + '/start', async ({ request }) => {
                requestBodies.push(request.body === null ? null : await request.text());
                await startGate.promise;
                return startedResponse();
            }),
            http.get(gamesUrl + '/' + startedSession.sessionId, () => {
                reads++;
                return HttpResponse.json(activeSavedSession);
            }),
        );

        // Opening home does not start or read a game.
        const { router, wrapper } = await openApp('/');
        await flushPromises();
        expect(wrapper.get('h1').text()).toBe('Dragons of Mugloar');
        expect(requestBodies).toEqual([]);
        expect(reads).toBe(0);

        // Two clicks while the POST is pending produce a single request.
        const start = wrapper.get('button');
        await Promise.all([ start.trigger('click'), start.trigger('click') ]);
        await vi.waitFor(() => expect(requestBodies).toEqual([ null ]));
        expect(start.attributes()).toHaveProperty('disabled');
        expect(router.currentRoute.value.path).toBe('/');
        startGate.resolve();

        // The local ID selects the persisted stats returned by GET.
        await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('Score42'));
        expect(router.currentRoute.value.path).toBe(savedPath);
        expect(requestBodies).toEqual([ null ]);
        expect(reads).toBe(1);
    });

    it('shows a failed start on home and lets the player retry', async () => {
        const failedStartHandler = http.post(gamesUrl + '/start', () => {
            return HttpResponse.json(upstreamError, { status: 502 });
        });
        server.use(failedStartHandler);

        // A rejected POST keeps the start action available.
        const { router, wrapper } = await openApp('/');
        await wrapper.get('button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toContain(upstreamError.code));
        expect(router.currentRoute.value.path).toBe('/');
        expect(wrapper.get('button').attributes()).not.toHaveProperty('disabled');

        // The next click can start and restore a session.
        server.use(
            http.post(gamesUrl + '/start', startedResponse),
            http.get(gamesUrl + '/' + startedSession.sessionId, () => HttpResponse.json(startedSession)),
        );
        await wrapper.get('button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('StatusACTIVE'));
        expect(router.currentRoute.value.path).toBe(savedPath);
    });

    it('keeps the saved game open when Start finishes after leaving home', async () => {
        const startGate = Promise.withResolvers<void>();
        const startReceived = Promise.withResolvers<void>();
        server.use(
            http.post(gamesUrl + '/start', async () => {
                startReceived.resolve();
                await startGate.promise;
                return startedResponse();
            }),
            http.get(gamesUrl + '/' + otherSession.sessionId, () => HttpResponse.json(otherSession)),
            http.get(gamesUrl + '/' + startedSession.sessionId, () => HttpResponse.json(startedSession)),
        );

        // Open an existing game while the POST is pending.
        const { router, wrapper } = await openApp('/');
        const fetchSpy = vi.spyOn(globalThis, 'fetch');
        await wrapper.get('button').trigger('click');
        await startReceived.promise;
        const startResponse = fetchSpy.mock.results[0].value;
        await router.push(otherPath);
        await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('Score81'));

        // Wait for the real API call and its page continuation to settle.
        startGate.resolve();
        expect((await startResponse).status).toBe(201);
        await flushPromises();
        expect(router.currentRoute.value.path).toBe(otherPath);
        expect(wrapper.get('dl').text()).toContain('Score81');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    });

    it('restores all saved stats on direct entry and on a fresh app at the same URL', async () => {
        let reads = 0;
        server.use(http.get(gamesUrl + '/' + savedSession.sessionId, () => {
            reads++;
            return HttpResponse.json(savedSession);
        }));

        // Direct entry reads the saved session and renders its lifecycle and stats.
        const { wrapper } = await openApp(savedPath);
        await vi.waitFor(() => wrapper.get('dl'));
        const displayedValues = wrapper.findAll('dd').map((field) => field.text());
        const expectedValues = [
            savedSession.status,
            savedSession.closeReason,
            String(savedSession.lives),
            String(savedSession.gold),
            String(savedSession.level),
            String(savedSession.score),
            String(savedSession.highScore),
            String(savedSession.turn),
        ];
        expect(displayedValues).toEqual(expectedValues);

        // Reload is represented by a fresh app and router at the same URL.
        wrapper.unmount();
        const reloaded = await openApp(savedPath);
        await vi.waitFor(() => {
            expect(reloaded.wrapper.get('dl').text()).toContain('High score' + savedSession.highScore);
        });
        expect(reads).toBe(2);
    });

    it.each(
        [
            {
                id: 'malformed',
                status: 400,
                error: invalidRequest,
            },
            {
                id: '00000000-0000-4000-8000-000000000099',
                status: 404,
                error: sessionNotFound,
            },
        ],
    )('displays a contracted session error for $id', async ({ id, status, error }) => {
        server.use(http.get(gamesUrl + '/' + id, () => HttpResponse.json(error, { status })));

        const { wrapper } = await openApp('/games/' + id);
        await vi.waitFor(() => {
            expect(wrapper.get('[role="alert"]').text()).toBe(error.code + ' — ' + error.message);
        });
        expect(wrapper.find('dl').exists()).toBe(false);
    });

    it.each(
        [
            {
                outcome: 'success',
                response: () => HttpResponse.json(savedSession),
            },
            {
                outcome: 'error',
                response: () => HttpResponse.json(sessionNotFound, { status: 404 }),
            },
        ],
    )('ignores obsolete $outcome responses while B loads and after B succeeds', async ({ response }) => {
        const firstGate = Promise.withResolvers<void>();
        const secondGate = Promise.withResolvers<void>();
        const otherGate = Promise.withResolvers<void>();
        let savedReads = 0;
        let oldSignal: AbortSignal | null | undefined;
        const obsoleteRequests: Promise<Response>[] = [];

        server.use(
            http.get(gamesUrl + '/' + savedSession.sessionId, async () => {
                const gate = savedReads++ === 0 ? firstGate : secondGate;
                await gate.promise;
                return response();
            }),
            http.get(gamesUrl + '/' + otherSession.sessionId, async () => {
                await otherGate.promise;
                return HttpResponse.json(otherSession);
            }),
        );

        // Let A's HTTP responses arrive despite abort so the state guards are exercised.
        const interceptedFetch = globalThis.fetch;
        vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
            if (String(input) !== gamesUrl + '/' + savedSession.sessionId) {
                return interceptedFetch(input, init);
            }
            oldSignal = init?.signal;
            const request = interceptedFetch(input, { ...init, signal: undefined });
            obsoleteRequests.push(request);
            return request;
        });

        // A's first response settles while B is pending.
        const { router, wrapper } = await openApp(savedPath);
        await vi.waitFor(() => expect(savedReads).toBe(1));
        await router.push(otherPath);
        await vi.waitFor(() => expect(oldSignal?.aborted).toBe(true));
        firstGate.resolve();
        await obsoleteRequests[0];
        await flushPromises();
        expect(wrapper.get('[role="status"]').text()).toContain('Loading');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
        expect(wrapper.find('dl').exists()).toBe(false);

        // A's second response settles after B succeeds.
        await router.push(savedPath);
        await vi.waitFor(() => expect(savedReads).toBe(2));
        await router.push(otherPath);
        otherGate.resolve();
        await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('Score81'));
        secondGate.resolve();
        await obsoleteRequests[1];
        await flushPromises();
        expect(wrapper.get('dl').text()).toContain('Score81');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    });
});
