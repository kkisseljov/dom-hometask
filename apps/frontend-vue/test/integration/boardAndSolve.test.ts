import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    base64SourceAd,
    boardSnapshot,
    estimatedBoardAd,
    lostLastLife,
    mixedSourceBoard,
    nextBoardSnapshot,
    nullSourceAd,
    omittedSourceAd,
    otherSession,
    rot13SourceAd,
    savedSession,
    sessionClosed,
    sessionNotFound,
    solvedAd,
    solveInProgress,
    staleSelection,
    startedSession,
    unknownSolveOutcome,
    unsupportedSourceAd,
    unsupportedSourceBoard,
    upstreamError,
    upstreamNotFound,
} from '../fixtures/gameResponses';
import { server } from '../server';
import { emptyHistoryHandler } from '../support/gameHandlers';
import { openApp } from '../support/openApp';

const gamesUrl = 'http://localhost:5173/api/v1/games';
const savedPath = '/games/' + savedSession.sessionId;
const otherPath = '/games/' + otherSession.sessionId;
const savedUrl = gamesUrl + '/' + startedSession.sessionId;
const otherUrl = gamesUrl + '/' + otherSession.sessionId;
const boardUrl = savedUrl + '/messages';
const solveUrl = savedUrl + '/solve/:adId';
const activeSessionAtZeroLives = { ...startedSession, lives: 0, turn: 5 };

beforeEach(() => {
    server.use(emptyHistoryHandler);
});

describe('manual notice board and solves', () => {
    async function openActiveGame() {
        server.use(http.get(savedUrl, () => HttpResponse.json(startedSession)));
        const app = await openApp(savedPath);
        await vi.waitFor(() => app.wrapper.get('section[aria-labelledby=notice-board-heading] button'));
        return app;
    }

    async function loadAds(wrapper: Awaited<ReturnType<typeof openApp>>['wrapper']) {
        await wrapper.get('section[aria-labelledby=notice-board-heading] button').trigger('click');
        await vi.waitFor(() => wrapper.get('tbody button'));
    }

    it('shows numeric source labels on cards and solves the marked ad as returned', async () => {
        const phoneViewport = {
            addEventListener: vi.fn(),
            removeEventListener: vi.fn(),
        };
        vi.stubGlobal('matchMedia', (query: string) => ({
            ...phoneViewport,
            matches: query === '(max-width: 40rem)',
        }));
        const requests: { pathname: string; body: unknown }[] = [];
        const mixedSourceBoardHandler = http.get(boardUrl, () => HttpResponse.json(mixedSourceBoard));
        const markedSolveHandler = http.post(solveUrl, async ({ request }) => {
            requests.push({ pathname: new URL(request.url).pathname, body: await request.json() });
            return HttpResponse.json(solvedAd);
        });
        server.use(mixedSourceBoardHandler, markedSolveHandler);

        try {
            // Open a saved game and explicitly load the mixed board in the card view.
            const { wrapper } = await openActiveGame();
            expect(wrapper.text()).toContain('Board not loaded.');
            await wrapper.get('section[aria-labelledby=notice-board-heading] button').trigger('click');
            await vi.waitFor(() => expect(wrapper.findAll('article')).toHaveLength(4));

            // The marker follows its ad and Spring's displayed fields are preserved.
            const [ base64Card, rot13Card, nullCard, omittedCard ] = wrapper.findAll('article');
            expect(base64Card.get('h3').text()).toBe(base64SourceAd.message + ' Base64 source');
            expect(rot13Card.get('h3').text()).toBe(rot13SourceAd.message + ' ROT13 source');
            expect(nullCard.get('h3').text()).toBe(nullSourceAd.message);
            expect(omittedCard.get('h3').text()).toBe(omittedSourceAd.message);
            for (const [ card, ad ] of [ [ base64Card, base64SourceAd ], [ rot13Card, rot13SourceAd ] ] as const) {
                const displayedDetails = card.findAll('dd').map((detail) => detail.text());
                const expectedDetails = [
                    String(ad.reward),
                    ad.expiresIn + ' turns',
                    ad.probability,
                    Math.round(ad.estimatedProbability * 100) + '%',
                ];
                expect(displayedDetails).toEqual(expectedDetails);
            }
            expect(nullCard.findAll('dd').at(-1)?.text()).toBe('—');

            // Solve posts the returned ID as one path segment and clears the board.
            await base64Card.get('button').trigger('click');
            await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toContain(solvedAd.message));
            const expectedRequest = {
                pathname: new URL(savedUrl).pathname + '/solve/' + encodeURIComponent(base64SourceAd.adId),
                body: { snapshotId: mixedSourceBoard.snapshotId },
            };
            expect(requests).toEqual([ expectedRequest ]);
            expect(wrapper.find('article').exists()).toBe(false);
            expect(wrapper.text()).toContain('Board not loaded.');
        } finally {
            vi.unstubAllGlobals();
        }
    });

    it('keeps an unsupported source marker row usable alongside a supported marker', async () => {
        const requests: { pathname: string; body: unknown }[] = [];
        const unsupportedSourceBoardHandler = http.get(boardUrl, () => HttpResponse.json(unsupportedSourceBoard));
        const unsupportedSourceSolveHandler = http.post(solveUrl, async ({ request }) => {
            requests.push({ pathname: new URL(request.url).pathname, body: await request.json() });
            return HttpResponse.json(solvedAd);
        });
        server.use(unsupportedSourceBoardHandler, unsupportedSourceSolveHandler);

        // The unsupported wire value leaves the row ordinary and carries no label.
        const { wrapper } = await openActiveGame();
        await loadAds(wrapper);
        const rows = wrapper.findAll('tbody tr');
        expect(rows).toHaveLength(2);
        const [ unsupportedRow, supportedRow ] = rows;
        expect(unsupportedRow.get('.message').text()).toBe(unsupportedSourceAd.message);
        expect(supportedRow.get('.message').text()).toBe(rot13SourceAd.message + ' ROT13 source');
        expect(unsupportedRow.findAll('td')[4].text()).toBe('—');
        expect(supportedRow.findAll('td')[4].text()).toBe(Math.round(rot13SourceAd.estimatedProbability * 100) + '%');

        // Solve uses the original selection and displays the regular feedback.
        await unsupportedRow.get('button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toContain(solvedAd.message));
        const expectedRequest = {
            pathname: new URL(savedUrl).pathname + '/solve/' + encodeURIComponent(unsupportedSourceAd.adId),
            body: { snapshotId: unsupportedSourceBoard.snapshotId },
        };
        expect(requests).toEqual([ expectedRequest ]);
        expect(wrapper.find('tbody tr').exists()).toBe(false);
    });

    it('loads only on demand and submits the selected snapshot and encoded ad ID once', async () => {
        const solveGate = Promise.withResolvers<void>();
        const requests: { url: string; contentType: string | null; body: unknown }[] = [];
        let boardReads = 0;
        const delayedSolveHandler = http.post(solveUrl, async ({ request }) => {
            const submission = {
                url: request.url,
                contentType: request.headers.get('content-type'),
                body: await request.json(),
            };
            requests.push(submission);
            await solveGate.promise;
            return HttpResponse.json(solvedAd);
        });
        server.use(
            http.get(boardUrl, () => {
                boardReads++;
                return HttpResponse.json(boardSnapshot);
            }),
            delayedSolveHandler,
        );

        // Direct entry and a fresh app at the same URL leave the board unloaded.
        const first = await openActiveGame();
        expect(first.wrapper.text()).toContain('Board not loaded.');
        first.wrapper.unmount();
        const { wrapper } = await openActiveGame();
        await flushPromises();
        expect(boardReads).toBe(0);

        // Load the board and check the fields rendered in its rows.
        await loadAds(wrapper);
        const ad = estimatedBoardAd;
        const rows = wrapper.findAll('tbody tr');
        const displayedFields = rows[0].findAll('td').slice(1, 5).map((field) => field.text());
        const expectedFields = [
            String(ad.reward),
            ad.expiresIn + ' turns',
            ad.probability,
            Math.round(ad.estimatedProbability * 100) + '%',
        ];
        expect(rows[0].get('.message').text()).toBe(ad.message);
        expect(displayedFields).toEqual(expectedFields);
        expect(rows[1].get('.difficulty').text()).toBe('—');
        expect(rows[1].findAll('td')[4].text()).toBe('—');

        // Repeated actions while the solve is pending produce one POST and no board GET.
        const solve = rows[0].get('button');
        const load = wrapper.get('section[aria-labelledby=notice-board-heading] button');
        await Promise.all([ solve.trigger('click'), solve.trigger('click'), load.trigger('click') ]);
        await vi.waitFor(() => expect(requests).toHaveLength(1));
        const expectedRequest = {
            url: savedUrl + '/solve/ad%2Fwith%20%3F%23%25',
            contentType: 'application/json',
            body: { snapshotId: boardSnapshot.snapshotId },
        };
        expect(requests[0]).toEqual(expectedRequest);
        expect(load.attributes()).toHaveProperty('disabled');
        expect(wrapper.get('dl').text()).toContain('Score' + startedSession.score);
        expect(boardReads).toBe(1);

        // The result clears the selection and updates the saved stats.
        solveGate.resolve();
        await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toContain(solvedAd.message));
        expect(wrapper.get('dl').text()).toContain('Score' + solvedAd.score);
        expect(wrapper.get('.solve-result').classes()).toContain('solve-success');
        const deltas = wrapper.findAll('[aria-label="Saved game stats"] .delta').map((delta) => delta.text());
        const expectedDeltas = [
            '+' + (solvedAd.gold - startedSession.gold),
            '+' + (solvedAd.score - startedSession.score),
            '+' + (solvedAd.turn - startedSession.turn),
        ];
        expect(deltas).toEqual(expectedDeltas);
        expect(wrapper.find('tbody tr').exists()).toBe(false);
        expect(boardReads).toBe(1);
        await loadAds(wrapper);
        expect(boardReads).toBe(2);
        expect(requests).toHaveLength(1);
    });

    it('preserves the selected sort when the board is fetched again', async () => {
        const [ first, second ] = boardSnapshot.messages;
        const tied = { ...second, adId: 'tied', message: 'Return a lost ring' };
        const messages = [ second, tied, first ];
        const submissions: unknown[] = [];
        let reads = 0;
        const sortedSolveHandler = http.post(solveUrl, async ({ params, request }) => {
            submissions.push({ adId: params.adId, body: await request.json() });
            return HttpResponse.json(solvedAd);
        });
        server.use(
            http.get(boardUrl, () => {
                const snapshot = reads++ === 0 ? boardSnapshot : nextBoardSnapshot;
                return HttpResponse.json({ ...snapshot, messages });
            }),
            sortedSolveHandler,
        );
        const { wrapper } = await openActiveGame();
        const displayedMessages = () => wrapper.findAll('tbody .message').map((cell) => cell.text());

        // Expiration starts descending and equal values keep their incoming order.
        await loadAds(wrapper);
        const [ expiration, reward ] = wrapper.findAll('.board-sort button');
        expect(expiration.text()).toContain('descending');
        expect(expiration.attributes('aria-pressed')).toBe('true');
        expect(displayedMessages()).toEqual([ first.message, second.message, tied.message ]);
        await expiration.trigger('click');
        expect(expiration.text()).toContain('ascending');
        expect(displayedMessages()).toEqual([ second.message, tied.message, first.message ]);

        // Switching resets the direction and fetching the board again preserves the selection.
        await reward.trigger('click');
        expect(reward.text()).toContain('descending');
        expect(reward.attributes('aria-pressed')).toBe('true');
        expect(displayedMessages()).toEqual([ second.message, tied.message, first.message ]);
        await loadAds(wrapper);
        expect(wrapper.get('.board-sort button[aria-pressed="true"]').text()).toContain('Reward');
        expect(displayedMessages()).toEqual([ second.message, tied.message, first.message ]);

        // The first visible row submits its own ID with the refreshed snapshot.
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(submissions).toHaveLength(1));
        const expected = { adId: second.adId, body: { snapshotId: nextBoardSnapshot.snapshotId } };
        expect(submissions[0]).toEqual(expected);
        await vi.waitFor(() => expect(wrapper.get('.solve-result').text()).toContain(solvedAd.message));
    });

    it('keeps stats on a failed board load and shows an empty board on explicit retry', async () => {
        let reads = 0;
        const failedBoardHandler = http.get(boardUrl, () => {
            reads++;
            return HttpResponse.json(upstreamError, { status: 502 });
        });
        server.use(failedBoardHandler);
        const { wrapper } = await openActiveGame();
        const load = wrapper.get('section[aria-labelledby=notice-board-heading] button');

        // The failed read leaves the board unloaded and preserves the session.
        await load.trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toContain(upstreamError.code));
        expect(wrapper.get('dl').text()).toContain('Score' + startedSession.score);
        expect(wrapper.text()).toContain('Board not loaded.');
        expect(reads).toBe(1);

        // The empty response represents a loaded board and offers another load.
        const emptyBoardHandler = http.get(boardUrl, () => {
            reads++;
            return HttpResponse.json({ ...boardSnapshot, messages: [] });
        });
        server.use(emptyBoardHandler);
        await load.trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain('No ads on this board.'));
        expect(wrapper.find('tbody button').exists()).toBe(false);
        expect(load.attributes()).not.toHaveProperty('disabled');
        expect(reads).toBe(2);
    });

    it('applies a failed solve result at zero lives and still allows an explicit board load', async () => {
        server.use(
            http.get(boardUrl, () => HttpResponse.json(boardSnapshot)),
            http.post(solveUrl, () => HttpResponse.json(lostLastLife)),
        );
        const { wrapper } = await openActiveGame();
        await loadAds(wrapper);
        await wrapper.get('tbody button').trigger('click');

        // The HTTP 200 response provides the result and the final saved stats.
        await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toContain(lostLastLife.message));
        const stats = wrapper.get('dl').text();
        expect(stats).toContain('Lives' + lostLastLife.lives);
        expect(stats).toContain('Status' + lostLastLife.status);
        expect(stats).toContain('Turn' + lostLastLife.turn);
        expect(wrapper.get('.solve-result').classes()).not.toContain('solve-success');
        const deltas = wrapper.findAll('[aria-label="Saved game stats"] .delta').map((delta) => delta.text());
        const expectedDeltas = [
            '−' + (startedSession.lives - lostLastLife.lives),
            '+' + (lostLastLife.turn - startedSession.turn),
        ];
        expect(deltas).toEqual(expectedDeltas);
        expect(wrapper.get('main a[href="/"]').attributes('href')).toBe('/');

        // A new board remains readable without offering any solves.
        await wrapper.get('section[aria-labelledby=notice-board-heading] button').trigger('click');
        await vi.waitFor(() => wrapper.get('tbody tr'));
        expect(wrapper.find('tbody button').exists()).toBe(false);
    });

    it.each(
        [
            {
                status: 409,
                failure: staleSelection,
            },
            {
                status: 502,
                failure: unknownSolveOutcome,
            },
            {
                status: 409,
                failure: solveInProgress,
            },
        ],
    )('invalidates the selection and surfaces $failure.code', async ({ status, failure }) => {
        let boardReads = 0;
        const selectionBodies: unknown[] = [];
        const rejectedSolveHandler = http.post(solveUrl, async ({ request }) => {
            selectionBodies.push(await request.json());
            return selectionBodies.length === 1
                   ? HttpResponse.json(failure, { status })
                   : HttpResponse.json(solvedAd);
        });
        server.use(
            http.get(boardUrl, () => HttpResponse.json(boardReads++ === 0 ? boardSnapshot : nextBoardSnapshot)),
            rejectedSolveHandler,
        );
        const { wrapper } = await openActiveGame();
        await loadAds(wrapper);

        // The HTTP error leaves the saved stats visible and removes the rejected selection.
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toContain(failure.message));
        expect(wrapper.get('[role="alert"]').text()).toContain(failure.code);
        expect(wrapper.get('dl').text()).toContain('Score' + startedSession.score);
        expect(wrapper.find('[role="status"]').exists()).toBe(false);
        expect(wrapper.find('[aria-label="Saved game stats"] .delta').exists()).toBe(false);
        expect(wrapper.find('tbody button').exists()).toBe(false);
        expect(selectionBodies).toEqual([ { snapshotId: boardSnapshot.snapshotId } ]);
        expect(boardReads).toBe(1);

        // Recoverable selections require an explicit load and use the next snapshot.
        if (failure.code === 'STALE_SELECTION') {
            expect(wrapper.get('[role="alert"]').text()).toContain('Load the board again');
        }
        await loadAds(wrapper);
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toContain(solvedAd.message));
        expect(selectionBodies[1]).toEqual({ snapshotId: nextBoardSnapshot.snapshotId });
        expect(boardReads).toBe(2);
    });

    it.each(
        [
            {
                outcome: 'ACTIVE with zero lives',
                saved: activeSessionAtZeroLives,
            },
            {
                outcome: 'INTERRUPTED',
                saved: savedSession,
            },
            {
                outcome: 'a failed saved-session read',
                saved: null,
            },
        ],
    )('recovers from SESSION_CLOSED with $outcome', async ({ saved }) => {
        const { wrapper } = await openActiveGame();
        let recoveryReads = 0;
        let boardReads = 0;
        let solves = 0;
        const closedSolveHandler = http.post(solveUrl, () => {
            solves++;
            return HttpResponse.json(sessionClosed, { status: 409 });
        });
        const closedSessionReadHandler = http.get(savedUrl, () => {
            recoveryReads++;
            return saved ? HttpResponse.json(saved) : HttpResponse.json(sessionNotFound, { status: 404 });
        });
        server.use(
            closedSolveHandler,
            closedSessionReadHandler,
            http.get(boardUrl, () => {
                boardReads++;
                return HttpResponse.json(boardSnapshot);
            }),
        );

        // Reject the solve and wait for its one saved-session read to settle.
        await loadAds(wrapper);
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toContain(sessionClosed.code));
        await vi.waitFor(() => expect(wrapper.find('[role="status"]').exists()).toBe(false));
        const expectedStats = saved ?? startedSession;
        const stats = wrapper.get('dl').text();
        expect(stats).toContain('Status' + expectedStats.status);
        expect(stats).toContain('Lives' + expectedStats.lives);
        expect(stats).toContain('Score' + expectedStats.score);
        expect(wrapper.find('tbody tr').exists()).toBe(false);
        expect(wrapper.get('main a[href="/"]').attributes('href')).toBe('/');
        expect({ recoveryReads, boardReads, solves }).toEqual({ recoveryReads: 1, boardReads: 1, solves: 1 });

        // Only an active session can fetch another board, and zero lives prevents solving.
        if (saved?.status === 'ACTIVE') {
            const load = wrapper.get('section[aria-labelledby=notice-board-heading] button');
            expect(load.attributes()).not.toHaveProperty('disabled');
            await load.trigger('click');
            await vi.waitFor(() => wrapper.get('tbody tr'));
            expect(wrapper.find('tbody button').exists()).toBe(false);
            expect({ recoveryReads, boardReads, solves }).toEqual({ recoveryReads: 1, boardReads: 2, solves: 1 });
        } else {
            expect(wrapper.find('section[aria-labelledby=notice-board-heading] button').exists()).toBe(false);
            if (saved === null) {
                expect(wrapper.get('[role="alert"]').text()).toContain(sessionNotFound.message);
            }
        }
    });

    it('re-reads an interrupted session after solve and gates direct entry the same way', async () => {
        const { wrapper } = await openActiveGame();
        let reads = 0;
        const interruptedSolveHandler = http.post(solveUrl, () => {
            return HttpResponse.json(upstreamNotFound, { status: 409 });
        });
        server.use(
            http.get(boardUrl, () => HttpResponse.json(boardSnapshot)),
            interruptedSolveHandler,
            http.get(savedUrl, () => {
                reads++;
                return HttpResponse.json(savedSession);
            }),
        );

        // The interruption triggers only a saved-session read.
        await loadAds(wrapper);
        await wrapper.get('tbody button').trigger('click');
        await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('Status' + savedSession.status));
        expect(wrapper.get('[role="alert"]').text()).toContain(upstreamNotFound.message);
        expect(wrapper.get('dl').text()).toContain('Score' + savedSession.score);
        expect(wrapper.find('section[aria-labelledby=notice-board-heading] button').exists()).toBe(false);
        expect(wrapper.get('main a[href="/"]').attributes('href')).toBe('/');
        expect(reads).toBe(1);

        // Reopening an interrupted game also gates board and solve actions.
        const direct = await openApp(savedPath);
        await vi.waitFor(() => direct.wrapper.get('dl'));
        expect(direct.wrapper.find('section[aria-labelledby=notice-board-heading] button').exists()).toBe(false);
        expect(direct.wrapper.get('main a[href="/"]').attributes('href')).toBe('/');
        expect(reads).toBe(2);
    });

    it.each(
        [
            {
                operation: 'board',
                outcome: 'success',
                response: () => HttpResponse.json(boardSnapshot),
            },
            {
                operation: 'board',
                outcome: 'error',
                response: () => HttpResponse.json(upstreamError, { status: 502 }),
            },
            {
                operation: 'solve',
                outcome: 'success',
                response: () => HttpResponse.json(solvedAd),
            },
            {
                operation: 'solve',
                outcome: 'error',
                response: () => HttpResponse.json(upstreamNotFound, { status: 409 }),
            },
            {
                operation: 'recovery read',
                outcome: 'success',
                response: () => HttpResponse.json(activeSessionAtZeroLives),
            },
            {
                operation: 'recovery read',
                outcome: 'error',
                response: () => HttpResponse.json(sessionNotFound, { status: 404 }),
            },
        ],
    )('ignores late $operation $outcome responses while B loads its board', async ({ operation, response }) => {
        const obsoleteGate = Promise.withResolvers<void>();
        const obsoleteReceived = Promise.withResolvers<void>();
        const nextGate = Promise.withResolvers<void>();
        const delayedObsoleteResponse = async () => {
            obsoleteReceived.resolve();
            await obsoleteGate.promise;
            return response();
        };
        const nextBoard = { ...nextBoardSnapshot, messages: [ boardSnapshot.messages[1] ] };
        const delayedNextBoardHandler = http.get(otherUrl + '/messages', async () => {
            await nextGate.promise;
            return HttpResponse.json(nextBoard);
        });
        const { router, wrapper } = await openActiveGame();
        const isRecoveryRead = operation === 'recovery read';
        const closedSolveResponse = () => HttpResponse.json(sessionClosed, { status: 409 });
        server.use(
            http.get(
                boardUrl,
                operation === 'board' ? delayedObsoleteResponse : () => HttpResponse.json(boardSnapshot),
            ),
            http.post(solveUrl, isRecoveryRead ? closedSolveResponse : delayedObsoleteResponse),
            http.get(otherUrl, () => HttpResponse.json(otherSession)),
            delayedNextBoardHandler,
        );
        if (isRecoveryRead) {
            server.use(http.get(savedUrl, delayedObsoleteResponse));
        }

        // Allow the old response to arrive despite abort, through the real API and MSW.
        const interceptedFetch = globalThis.fetch;
        type ObsoleteRequest = { reply: Promise<Response>; signal: RequestInit['signal'] };
        const obsoleteRequest = Promise.withResolvers<ObsoleteRequest>();
        vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
            const path = String(input);
            const isObsoleteBoard = operation === 'board' && path === boardUrl;
            const isObsoleteSolve = operation === 'solve' && path.startsWith(savedUrl + '/solve/');
            const isObsoleteRecovery = isRecoveryRead && path === savedUrl;
            const isObsolete = isObsoleteBoard || isObsoleteSolve || isObsoleteRecovery;
            if (!isObsolete) {
                return interceptedFetch(input, init);
            }
            const reply = interceptedFetch(input, { ...init, signal: undefined });
            obsoleteRequest.resolve({ reply, signal: init?.signal });
            return reply;
        });
        if (operation === 'solve' || isRecoveryRead) {
            await loadAds(wrapper);
            await wrapper.get('tbody button').trigger('click');
        } else {
            await wrapper.get('section[aria-labelledby=notice-board-heading] button').trigger('click');
        }
        await obsoleteReceived.promise;

        // B starts loading its own board before A settles.
        await router.push(otherPath);
        await vi.waitFor(() => expect(wrapper.get('dl').text()).toContain('Score' + otherSession.score));
        await wrapper.get('section[aria-labelledby=notice-board-heading] button').trigger('click');
        const { reply, signal } = await obsoleteRequest.promise;
        expect(signal?.aborted).toBe(true);
        obsoleteGate.resolve();
        await reply;
        await flushPromises();
        expect(wrapper.get('[role="status"]').text()).toContain('Loading board');
        expect(wrapper.get('section[aria-labelledby=notice-board-heading] button').attributes()).toHaveProperty(
            'disabled');
        expect(wrapper.find('[role="alert"]').exists()).toBe(false);
        expect(wrapper.find('tbody tr').exists()).toBe(false);
        expect(wrapper.get('dl').text()).toContain('Score' + otherSession.score);

        // Only B's snapshot becomes visible.
        nextGate.resolve();
        await vi.waitFor(() => {
            expect(wrapper.get('tbody .message').text()).toBe(nextBoard.messages[0].message);
        });
        expect(wrapper.findAll('tbody tr')).toHaveLength(1);
    });
});
