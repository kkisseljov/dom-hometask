import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    boardSnapshot,
    lostAttempt,
    lostLastLife,
    otherSession,
    savedSession,
    solvedAd,
    staleSelection,
    startedSession,
    successfulAttempt,
    unknownAttempt,
    unknownSolveOutcome,
    upstreamError,
    upstreamNotFound,
} from '../../test/fixtures/gameResponses';
import { server } from '../../test/server';
import { openApp } from '../../test/support/openApp';

const gamesUrl = 'http://localhost:5173/api/v1/games';
const savedPath = '/games/' + savedSession.sessionId;
const otherPath = '/games/' + otherSession.sessionId;
const savedUrl = gamesUrl + '/' + startedSession.sessionId;
const otherUrl = gamesUrl + '/' + otherSession.sessionId;
const boardUrl = savedUrl + '/messages';
const solveUrl = savedUrl + '/solve/:adId';
const historyUrl = savedUrl + '/history';
const historySection = 'section[aria-labelledby="solve-history-heading"]';
const activeSessionAtZeroLives = { ...startedSession, lives: 0, turn: 5 };

describe('solve history', () => {
    const attempts = [ successfulAttempt, lostAttempt, unknownAttempt ];
    const historyResponse = (savedAttempts: typeof attempts = attempts) => {
        return HttpResponse.json({ sessionId: savedSession.sessionId, attempts: savedAttempts });
    };

    beforeEach(() => {
        server.use(http.get(savedUrl, () => HttpResponse.json(startedSession)));
    });

    it('restores server-ordered history in a compact table with distinct outcomes', async () => {
        const historyHandlers = [
            http.get(savedUrl, () => HttpResponse.json(savedSession)),
            http.get(historyUrl, () => historyResponse()),
        ];
        server.use(...historyHandlers);

        // An interrupted game still shows all attempts and their saved details.
        const { wrapper } = await openApp(savedPath);
        const history = wrapper.get(historySection);
        await vi.waitFor(() => expect(history.findAll('tbody tr')).toHaveLength(attempts.length));
        const headings = history.findAll('th').map((cell) => cell.text());
        expect(headings).toEqual([
            'Turn',
            'Ad message',
            'Reward',
            'Lives',
        ]);

        const rows = history.findAll('tbody tr');
        const displayedValues = rows.map((row) => row.findAll('td').map((cell) => {
            return cell.find('span').exists() ? cell.get('span').text() : cell.text();
        }));
        const expectedValues = attempts.map((attempt) => [
            String(attempt.after?.turn ?? '—'),
            attempt.adMessage,
            String(attempt.reward),
            String(attempt.after?.lives ?? '—'),
        ]);
        expect(displayedValues).toEqual(expectedValues);

        expect(rows[0].classes()).toContain('success');
        expect(rows[0].get('.message .visually-hidden').text()).toBe('Success');
        expect(rows[1].classes()).toContain('loss');
        expect(rows[1].get('.message .visually-hidden').text()).toBe('Game loss');
        expect(rows[2].classes()).toEqual([]);
        expect(rows[2].get('.message .unknown-outcome').text()).toBe('Unknown outcome');
    });

    it('shows empty history and restores saved attempts on reload at zero lives', async () => {
        server.use(
            http.get(savedUrl, () => HttpResponse.json(activeSessionAtZeroLives)),
            http.get(historyUrl, () => historyResponse([])),
        );
        const first = await openApp(savedPath);
        await vi.waitFor(() => expect(first.wrapper.get(historySection).text()).toContain('No solve attempts yet.'));
        first.wrapper.unmount();

        server.use(http.get(historyUrl, () => historyResponse()));
        const reloaded = await openApp(savedPath);
        await vi.waitFor(() => expect(reloaded.wrapper.get(historySection).findAll('tbody tr')).toHaveLength(3));
    });

    it.each([
        { response: solvedAd, status: 200, recorded: true },
        { response: lostLastLife, status: 200, recorded: true },
        { response: unknownSolveOutcome, status: 502, recorded: true },
        { response: upstreamNotFound, status: 409, recorded: true },
        { response: staleSelection, status: 409, recorded: false },
    ])('refreshes recorded attempts only for $response.message', async ({ response, status, recorded }) => {
        let historyReads = 0;
        let boardReads = 0;
        let solves = 0;
        const refreshedAttempt = { ...unknownAttempt, adMessage: 'Ad text from the saved history response' };
        const recordedSolveHandler = http.post(solveUrl, () => {
            solves++;
            return HttpResponse.json(response, { status });
        });
        const historyAfterSolveHandler = http.get(historyUrl, () => {
            historyReads++;
            return historyResponse(historyReads === 1 ? [] : [ refreshedAttempt ]);
        });
        server.use(
            recordedSolveHandler,
            historyAfterSolveHandler,
            http.get(boardUrl, () => {
                boardReads++;
                return HttpResponse.json(boardSnapshot);
            }),
        );

        // Board and solve requests occur only after their corresponding clicks.
        const { wrapper } = await openApp(savedPath);
        const history = wrapper.get(historySection);
        await vi.waitFor(() => expect(history.text()).toContain('No solve attempts yet.'));
        expect([ historyReads, boardReads, solves ]).toEqual([ 1, 0, 0 ]);
        await wrapper.get('[aria-labelledby="notice-board-heading"] button').trigger('click');
        await vi.waitFor(() => wrapper.get('tbody button'));

        // An interrupted session can recover while the history read completes.
        server.use(http.get(savedUrl, () => HttpResponse.json(savedSession)));
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(response.message));
        if (response === upstreamNotFound) {
            await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('StatusINTERRUPTED'));
        }
        const expectedHistory = recorded ? refreshedAttempt.adMessage : 'No solve attempts yet.';
        await vi.waitFor(() => expect(history.text()).toContain(expectedHistory));
        await flushPromises();
        expect([ historyReads, boardReads, solves ]).toEqual([ recorded ? 2 : 1, 1, 1 ]);
    });

    it('retries failed history reads without clearing the board, feedback, or the last successful history', async () => {
        const refreshGate = Promise.withResolvers<void>();
        let historyReads = 0;
        let boardReads = 0;
        const failingHistoryHandler = http.get(historyUrl, async () => {
            historyReads++;
            if (historyReads === 3) {
                await refreshGate.promise;
            }
            return historyReads % 2 === 0
                ? historyResponse([ successfulAttempt ])
                : HttpResponse.json(upstreamError, { status: 502 });
        });
        server.use(
            failingHistoryHandler,
            http.post(solveUrl, () => HttpResponse.json(solvedAd)),
            http.get(boardUrl, () => {
                boardReads++;
                return HttpResponse.json(boardSnapshot);
            }),
        );

        // Initial failure leaves the board action usable and supports a history-only retry.
        const { wrapper } = await openApp(savedPath);
        const history = wrapper.get(historySection);
        const load = () => wrapper.get('[aria-labelledby="notice-board-heading"] button').trigger('click');
        await vi.waitFor(() => expect(history.get('[role="alert"]').text()).toContain(upstreamError.code));
        expect(history.text()).not.toContain('No solve attempts yet.');
        await load();
        await vi.waitFor(() => wrapper.get('tbody button'));
        await history.get('button').trigger('click');
        await vi.waitFor(() => expect(history.text()).toContain(successfulAttempt.adMessage));
        expect(wrapper.find('tbody button').exists()).toBe(true);

        // The post-solve refresh preserves history while pending and fails after a new board loads.
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(history.get('[role="status"]').text()).toContain('Refreshing'));
        expect(history.text()).toContain(successfulAttempt.adMessage);
        await vi.waitFor(() => expect(wrapper.get('.solve-result').text()).toContain(solvedAd.message));
        await load();
        await vi.waitFor(() => wrapper.get('tbody button'));
        refreshGate.resolve();
        await vi.waitFor(() => expect(history.get('[role="alert"]').text()).toContain(upstreamError.code));
        expect(history.text()).toContain(successfulAttempt.adMessage);
        expect(wrapper.find('tbody button').exists()).toBe(true);
        expect(wrapper.get('dl').text()).toContain('Score' + solvedAd.score);
        expect(wrapper.get('.solve-result').text()).toContain(solvedAd.message);

        // Retry leaves the board untouched and clears the history error.
        await history.get('button').trigger('click');
        await vi.waitFor(() => expect(history.find('[role="status"]').exists()).toBe(false));
        expect(history.find('[role="alert"]').exists()).toBe(false);
        expect(wrapper.find('tbody button').exists()).toBe(true);
        expect([ historyReads, boardReads ]).toEqual([ 4, 2 ]);
    });

    it.each([
        { replacement: 'route change', oldFails: true },
        { replacement: 'route change', oldFails: false },
        { replacement: 'solve refresh', oldFails: false },
    ])('ignores a late entry read after $replacement (old failure: $oldFails)', async ({ replacement, oldFails }) => {
        const oldGate = Promise.withResolvers<void>();
        const nextGate = Promise.withResolvers<void>();
        const oldRequest = Promise.withResolvers<{ reply: Promise<Response>; signal: RequestInit['signal'] }>();
        const nextAttempt = { ...lostAttempt, adMessage: 'History after the newer read' };
        let reads = 0;
        const overlappingHistoryHandler = http.get(historyUrl, async () => {
            if (++reads === 1) {
                await oldGate.promise;
                return oldFails
                    ? HttpResponse.json(upstreamError, { status: 502 })
                    : historyResponse([ successfulAttempt ]);
            }
            return historyResponse([ nextAttempt ]);
        });
        const nextRouteHistoryHandler = http.get(otherUrl + '/history', async () => {
            await nextGate.promise;
            return HttpResponse.json({ sessionId: otherSession.sessionId, attempts: [ nextAttempt ] });
        });
        server.use(
            overlappingHistoryHandler,
            nextRouteHistoryHandler,
            http.get(otherUrl, () => HttpResponse.json(otherSession)),
            http.get(boardUrl, () => HttpResponse.json(boardSnapshot)),
            http.post(solveUrl, () => HttpResponse.json(solvedAd)),
        );

        // Let the first MSW response settle even when the app aborts it.
        const interceptedFetch = globalThis.fetch;
        let captured = false;
        vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
            if (String(input) !== historyUrl || captured) {
                return interceptedFetch(input, init);
            }
            captured = true;
            const reply = interceptedFetch(input, { ...init, signal: undefined });
            oldRequest.resolve({ reply, signal: init?.signal });
            return reply;
        });
        const { router, wrapper } = await openApp(savedPath);
        const history = wrapper.get(historySection);
        const { reply, signal } = await oldRequest.promise;
        expect(history.get('[role="status"]').text()).toContain('Loading');

        // Test old failures during B's read and old successes after the newer rows appear.
        if (replacement === 'route change') {
            await router.push(otherPath);
            await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('Score' + otherSession.score));
            if (!oldFails) {
                nextGate.resolve();
            }
        } else {
            const load = await vi.waitFor(() => wrapper.get('[aria-labelledby="notice-board-heading"] button'));
            await load.trigger('click');
            const solve = await vi.waitFor(() => wrapper.get('tbody button'));
            await solve.trigger('click');
        }
        if (!oldFails) {
            await vi.waitFor(() => expect(history.text()).toContain(nextAttempt.adMessage));
        }

        expect(signal?.aborted).toBe(true);
        oldGate.resolve();
        await reply;
        await flushPromises();
        if (oldFails) {
            expect(history.get('[role="status"]').text()).toContain('Loading');
            expect(history.find('[role="alert"]').exists()).toBe(false);
            nextGate.resolve();
        }

        await vi.waitFor(() => expect(history.text()).toContain(nextAttempt.adMessage));
        expect(history.text()).not.toContain(successfulAttempt.adMessage);
        expect(history.find('[role="alert"]').exists()).toBe(false);
        expect(history.find('[role="status"]').exists()).toBe(false);
    });
});