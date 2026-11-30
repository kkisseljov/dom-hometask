import { flushPromises, type VueWrapper } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    boardSnapshot,
    nextBoardSnapshot,
    otherSession,
    savedSession,
    sessionClosed,
    solvedAd,
    staleSelection,
    startedSession,
    upstreamError,
} from '../../test/fixtures/gameResponses';
import {
    boughtPotion,
    firstObservation,
    nextOffers,
    offer,
    offers,
    purchase,
    purchaseHistory,
    secondObservation,
    thirdObservation,
} from '../../test/fixtures/shopResponses';
import { server } from '../../test/server';
import { emptyHistoryHandler } from '../../test/support/gameHandlers';
import { openApp } from '../../test/support/openApp';

const gamePath = '/games/' + startedSession.sessionId;
const shopPath = gamePath + '/shop';
const url = 'http://localhost:5173/api/v1' + gamePath;
const buyUrl = url + '/shop/buy/' + encodeURIComponent(offer.id);
const reputationUrl = url + '/reputation/history';
const investigateUrl = url + '/investigate/reputation';
const purchaseHistoryUrl = url + '/shop/history';
const zeroLives = { ...startedSession, lives: 0, gold: 3 };

function attemptsResponse(attempts = purchaseHistory) {
    return HttpResponse.json({ sessionId: startedSession.sessionId, attempts });
}

function control(wrapper: VueWrapper, label: string) {
    const found = wrapper.findAll('button, a').find((element) => {
        return (element.attributes('aria-label') ?? element.text()) === label;
    });
    expect(found, label).toBeDefined();
    return found!;
}

function statValues(wrapper: VueWrapper) {
    const fields = wrapper.get('[aria-label="Saved game stats"]').findAll('dd');
    return fields.map((value) => value.text().split(/\s/)[0]);
}

function reputationValues(wrapper: VueWrapper) {
    return wrapper.get('[aria-label="Latest reputation"]').findAll('dd').map((value) => value.text());
}

beforeEach(() => {
    server.use(
        emptyHistoryHandler,
        http.get(url, () => HttpResponse.json(startedSession)),
        http.get(url + '/messages', () => HttpResponse.json(boardSnapshot)),
        http.get(url + '/shop', () => HttpResponse.json(offers)),
    );
});

describe('shared game and shop', () => {
    it.each([
                { path: gamePath, session: startedSession },
                { path: shopPath, session: savedSession },
            ])(
        'opens $path directly and restores it in a fresh app with saved reads only',
        async ({ path, session }) => {
            server.use(
                http.get(url, () => HttpResponse.json(session)),
                http.get(purchaseHistoryUrl, () => attemptsResponse()),
                http.get(reputationUrl, () => HttpResponse.json([ firstObservation ])),
            );
            const requests = vi.spyOn(globalThis, 'fetch');
            const expectedUrls = [ url, purchaseHistoryUrl, reputationUrl ];
            if (path === gamePath) {
                expectedUrls.push(url + '/history');
            }

            // Each mount starts with saved state and no volatile snapshot.
            for (let mount = 0; mount < 2; mount++) {
                const { wrapper } = await openApp(path);
                await vi.waitFor(() => expect(wrapper.text()).toContain('1 unknown'));
                const expectedReputation = [
                    String(firstObservation.people),
                    String(firstObservation.state),
                    String(firstObservation.underworld),
                ];
                await vi.waitFor(() => expect(reputationValues(wrapper)).toEqual(expectedReputation));
                expect(statValues(wrapper)).toContain(String(session.score));
                expect(wrapper.find('[aria-label="Latest reputation"] .delta').exists()).toBe(false);
                expect(wrapper.findAll('button').map((button) => button.text())).not.toContain('Buy');
                expect(wrapper.text()).toContain(path === gamePath ? 'Board not loaded.' : 'Start a new game');
                wrapper.unmount();
            }

            const actual = requests.mock.calls.map(([ target, init ]) => [ String(target), init?.method ?? 'GET' ]);
            expect(actual.sort()).toEqual(expectedUrls.flatMap((target) => [
                [ target, 'GET' ],
                [ target, 'GET' ],
            ]).sort());
        },
    );

    const lowercaseSessionId = '25f273a7-744e-4527-82ac-cb7f3ef03eb0';
    const uppercaseShopPath = '/games/' + lowercaseSessionId.toUpperCase() + '/shop';
    const uppercaseHistoryUrl = 'http://localhost:5173/api/v1' + uppercaseShopPath + '/history';

    it.each([
                {
                    outcome: 'restores the same UUID in lowercase',
                    responseId: lowercaseSessionId,
                    matchesSession: true,
                },
                {
                    outcome: 'rejects a different UUID',
                    responseId: otherSession.sessionId,
                    matchesSession: false,
                },
            ])('$outcome on a direct uppercase shop URL', async ({ responseId, matchesSession }) => {
        const historyRequests: string[] = [];
        const savedGameUrl = 'http://localhost:5173/api/v1/games/' + lowercaseSessionId.toUpperCase();
        const uppercasePurchaseHistoryHandler = http.get(uppercaseHistoryUrl, ({ request }) => {
            historyRequests.push(request.url);
            return HttpResponse.json({ sessionId: responseId, attempts: [ purchase ] });
        });
        server.use(
            http.get(savedGameUrl, () => HttpResponse.json({ ...startedSession, sessionId: lowercaseSessionId })),
            uppercasePurchaseHistoryHandler,
        );

        const { wrapper } = await openApp(uppercaseShopPath);
        const strip = wrapper.get('[aria-label="Purchase history"]');
        await vi.waitFor(() => wrapper.get('[aria-label="Saved game stats"]'));
        if (matchesSession) {
            const observedSpend = purchase.before.gold - purchase.after.gold;
            await vi.waitFor(() => expect(strip.get('strong').text()).toBe('Observed gold spent: ' + observedSpend));
            expect(strip.find('[role="alert"]').exists()).toBe(false);
        } else {
            await vi.waitFor(() => expect(strip.get('[role="alert"]').text()).toContain(
                'Spring returned invalid purchase history.',
            ));
            expect(strip.find('strong').exists()).toBe(false);
        }
        expect(historyRequests).toEqual([ uppercaseHistoryUrl ]);
    });

    it('keeps the shared layout mounted and reconciles a pending Buy after returning to the board', async () => {
        const gate = Promise.withResolvers<void>();
        const requests: { url: string; body: unknown }[] = [];
        let reads = 0;
        server.use(
            http.get(url, () => {
                reads++;
                return HttpResponse.json(startedSession);
            }),
            http.post(buyUrl, async ({ request }) => {
                requests.push({ url: request.url, body: await request.json() });
                await gate.promise;
                return HttpResponse.json(boughtPotion);
            }),
        );

        // Load both snapshots and keep them across a round trip.
        const { wrapper, router } = await openApp(gamePath);
        await vi.waitFor(() => control(wrapper, 'Load board'));
        expect(wrapper.text()).toContain('No saved purchases.');
        expect(wrapper.text()).toContain('Reputation unknown.');
        await control(wrapper, 'Load board').trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(boardSnapshot.messages[0].message));
        expect(control(wrapper, 'Open shop').attributes('href')).toBe(shopPath);
        await control(wrapper, 'Open shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Load shop'));
        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name));
        expect(wrapper.text()).toContain(offer.cost + ' gold');
        expect(wrapper.text()).toContain(offer.description);
        expect(control(wrapper, 'Return to notice board').attributes('href')).toBe(gamePath);
        await control(wrapper, 'Return to notice board').trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(boardSnapshot.messages[0].message));
        await router.push(shopPath);

        // While buying, the board stays visible and the competing action controls are disabled.
        const buy = control(wrapper, 'Buy ' + offer.name);
        await Promise.all([ buy.trigger('click'), buy.trigger('click') ]);
        await vi.waitFor(() => expect(requests).toEqual([
                                                            {
                                                                url: buyUrl,
                                                                body: { shopSnapshotId: offers.shopSnapshotId },
                                                            },
                                                        ]));
        await router.push(gamePath);
        expect(control(wrapper, 'Load board').attributes()).toHaveProperty('disabled');
        expect(control(wrapper, 'Solve').attributes()).toHaveProperty('disabled');

        // The completed result updates the shared stats and invalidates both snapshots.
        gate.resolve();
        await vi.waitFor(() => expect(wrapper.text()).toContain('Purchase succeeded.'));
        expect(statValues(wrapper)).toEqual([
                                                boughtPotion.status,
                                                String(boughtPotion.lives),
                                                String(boughtPotion.gold),
                                                String(boughtPotion.level),
                                                String(boughtPotion.score),
                                                String(boughtPotion.highScore),
                                                String(boughtPotion.turn),
                                            ]);
        expect(wrapper.text()).toContain('Board not loaded.');
        await router.push(shopPath);
        expect(wrapper.text()).toContain('Offers not loaded.');
        expect(reads).toBe(1);
        expect(requests).toHaveLength(1);
    });

    it.each([
                {
                    result: 'rejected',
                    outcome: false,
                    response: () => HttpResponse.json({ ...boughtPotion, shoppingSuccess: false }),
                    feedback: 'Purchase rejected.',
                },
                {
                    result: 'unknown',
                    outcome: null,
                    response: () => HttpResponse.json(
                        { ...upstreamError, attemptId: purchase.attemptId },
                        { status: 502 },
                    ),
                    feedback: 'Purchase outcome unknown.',
                },
            ])('refreshes saved history after a $result Buy at zero lives and below price', async (scenario) => {
        let captures = 0;
        let boardCaptures = 0;
        let historyReads = 0;
        const bodies: unknown[] = [];
        server.use(
            http.get(url, () => HttpResponse.json(zeroLives)),
            http.get(url + '/shop', () => HttpResponse.json(++captures === 1 ? offers : nextOffers)),
            http.get(
                url + '/messages',
                () => HttpResponse.json(++boardCaptures === 1 ? boardSnapshot : nextBoardSnapshot),
            ),
            http.get(purchaseHistoryUrl, () => {
                historyReads++;
                return attemptsResponse(bodies.length ? [ { ...purchase, shoppingSuccess: scenario.outcome } ] : []);
            }),
            http.post(buyUrl, async ({ request }) => {
                bodies.push(await request.json());
                return scenario.response();
            }),
        );

        // Active zero-lives state permits capture and Buy even with insufficient displayed gold.
        const { wrapper, router } = await openApp(gamePath);
        await vi.waitFor(() => control(wrapper, 'Load board'));
        await control(wrapper, 'Load board').trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(boardSnapshot.messages[0].message));
        expect(wrapper.findAll('button').map((button) => button.text())).not.toContain('Solve');
        await router.push(shopPath);
        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name)).then((buy) => buy.trigger('click'));
        await vi.waitFor(() => expect(wrapper.text()).toContain(scenario.feedback));
        await vi.waitFor(() => expect(wrapper.text()).toContain('1 ' + scenario.result));
        const expectedStats = scenario.outcome === null ? zeroLives : boughtPotion;
        expect(statValues(wrapper)).toEqual([
            expectedStats.status,
            String(expectedStats.lives),
            String(expectedStats.gold),
            String(expectedStats.level),
            String(expectedStats.score),
            String(expectedStats.highScore),
            String(expectedStats.turn),
        ]);
        expect(historyReads).toBe(2);
        expect(wrapper.text()).toContain('Offers not loaded.');

        // Neither capture nor retry happens until the player acts again.
        await router.push(gamePath);
        expect(wrapper.text()).toContain('Board not loaded.');
        expect([ captures, boardCaptures, bodies.length ]).toEqual([ 1, 1, 1 ]);
        await control(wrapper, 'Load board').trigger('click');
        await vi.waitFor(() => expect(boardCaptures).toBe(2));
        await router.push(shopPath);
        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name)).then((buy) => buy.trigger('click'));
        await vi.waitFor(() => expect(bodies).toEqual([
                                                          { shopSnapshotId: offers.shopSnapshotId },
                                                          { shopSnapshotId: nextOffers.shopSnapshotId },
                                                      ]));
    });

    it('summarizes observed spend and keeps every historical offer in details', async () => {
        server.use(http.get(purchaseHistoryUrl, () => attemptsResponse()));
        const { wrapper } = await openApp(shopPath);
        const strip = wrapper.get('[aria-label="Purchase history"]');
        const observedSpend = purchase.before.gold - purchase.after.gold;
        await vi.waitFor(() => expect(strip.get('strong').text()).toBe('Observed gold spent: ' + observedSpend));
        expect(strip.text()).toContain('2 successful');
        expect(strip.text()).toContain('1 rejected');
        expect(strip.text()).toContain('1 unknown');
        expect(strip.text()).toContain('Spend unavailable for 1 successful');
        expect(strip.findAll('li').map((row) => row.text())).toEqual(
            [ 'Successful', 'Rejected', 'Unknown outcome', 'Successful' ].map((outcome) => {
                return purchase.itemName + ' (' + purchase.cost + ' gold) · ' + outcome;
            }),
        );
    });

    it('uses dispatch order and preserves an investigation completed before history arrives', async () => {
        const historyGate = Promise.withResolvers<void>();
        const oldHistory = Promise.withResolvers<void>();
        const requests: (ReadableStream | null)[] = [];
        server.use(
            http.get(url, () => HttpResponse.json(savedSession)),
            http.get(reputationUrl, async () => {
                await historyGate.promise;
                oldHistory.resolve();
                return HttpResponse.json([ firstObservation, secondObservation ]);
            }),
            http.post(investigateUrl, ({ request }) => {
                requests.push(request.body);
                return HttpResponse.json(thirdObservation);
            }),
        );
        const { wrapper } = await openApp(shopPath);
        const investigate = await vi.waitFor(() => control(wrapper, 'Investigate reputation'));
        expect(requests).toEqual([]);
        const stats = statValues(wrapper);

        // Interrupted saved games can explicitly investigate, with no body and one POST.
        await Promise.all([ investigate.trigger('click'), investigate.trigger('click') ]);
        await vi.waitFor(() => expect(reputationValues(wrapper)).toEqual([ '-0.1', '0', '0.15' ]));
        expect(requests).toEqual([ null ]);

        // The late GET supplies the immediately preceding observation without replacing the POST.
        historyGate.resolve();
        await oldHistory.promise;
        await vi.waitFor(() => expect(reputationValues(wrapper)).toEqual([ '-0.1 −0.4', '0', '0.15 +0.35' ]));
        expect(statValues(wrapper)).toEqual(stats);
    });

    it.each([
                {
                    outcome: 'success',
                    response: () => HttpResponse.json(thirdObservation),
                    feedback: 'Reputation updated.',
                    expectedValues: [ '-0.1 −0.4', '0', '0.15 +0.35' ],
                },
                {
                    outcome: 'HTTP 502',
                    response: () => HttpResponse.json(upstreamError, { status: 502 }),
                    feedback: upstreamError.message,
                    expectedValues: [ '0.3 +0.2', '0 −0.4', '-0.2' ],
                },
            ])('preserves both snapshots and saved stats after investigation $outcome', async (scenario) => {
        let boardCaptures = 0;
        let shopCaptures = 0;
        const buyBodies: unknown[] = [];
        const investigateHandler = http.post(investigateUrl, scenario.response);
        const originalSnapshotBuyHandler = http.post(buyUrl, async ({ request }) => {
            buyBodies.push(await request.json());
            return HttpResponse.json(boughtPotion);
        });
        const activeSession = { ...savedSession, status: startedSession.status, closeReason: null };
        server.use(
            http.get(url, () => HttpResponse.json(activeSession)),
            http.get(reputationUrl, () => HttpResponse.json([ firstObservation, secondObservation ])),
            http.get(
                url + '/messages',
                () => HttpResponse.json(++boardCaptures === 1 ? boardSnapshot : nextBoardSnapshot),
            ),
            http.get(url + '/shop', () => HttpResponse.json(++shopCaptures === 1 ? offers : nextOffers)),
            investigateHandler,
            originalSnapshotBuyHandler,
        );

        // Explicitly load both snapshots and capture the saved header before investigation.
        const { wrapper, router } = await openApp(gamePath);
        const loadBoard = await vi.waitFor(() => control(wrapper, 'Load board'));
        await loadBoard.trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(boardSnapshot.messages[0].message));
        await router.push(shopPath);
        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name));
        await vi.waitFor(() => expect(reputationValues(wrapper)).toEqual([ '0.3 +0.2', '0 −0.4', '-0.2' ]));
        const savedStats = wrapper.get('[aria-label="Saved game stats"]').text();

        // The control describes its cost, and the response changes only reputation feedback and values.
        const investigate = control(wrapper, 'Investigate reputation');
        const costHint = wrapper.get('#' + investigate.attributes('aria-describedby'));
        expect(costHint.text()).toBe('Costs 1 turn.');
        await investigate.trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(scenario.feedback));
        expect(reputationValues(wrapper)).toEqual(scenario.expectedValues);
        expect(wrapper.get('[aria-label="Saved game stats"]').text()).toBe(savedStats);
        expect(wrapper.text()).toContain(offer.description);

        // The board and original offer still work without another capture.
        await router.push(gamePath);
        expect(wrapper.text()).toContain(boardSnapshot.messages[0].message);
        expect(control(wrapper, 'Solve').attributes()).not.toHaveProperty('disabled');
        await router.push(shopPath);
        await control(wrapper, 'Buy ' + offer.name).trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain('Purchase succeeded.'));
        expect(buyBodies).toEqual([ { shopSnapshotId: offers.shopSnapshotId } ]);
        expect([ boardCaptures, shopCaptures ]).toEqual([ 1, 1 ]);
    });

    it('preserves snapshots across contention and investigation, then retires just the stale offer', async () => {
        const actionInProgress = { code: 'ACTION_IN_PROGRESS', message: 'Another action is pending.' };
        const bodies: unknown[] = [];
        let historyReads = 0;
        let captures = 0;
        server.use(
            http.get(purchaseHistoryUrl, () => {
                historyReads++;
                return attemptsResponse([]);
            }),
            http.get(url + '/shop', () => HttpResponse.json(++captures === 1 ? offers : nextOffers)),
            http.get(reputationUrl, () => HttpResponse.json([ firstObservation, secondObservation ])),
            http.post(investigateUrl, () => HttpResponse.json(actionInProgress, { status: 409 })),
            http.post(url + '/solve/' + encodeURIComponent(boardSnapshot.messages[0].adId), () => {
                return HttpResponse.json(solvedAd);
            }),
            http.post(buyUrl, async ({ request }) => {
                bodies.push(await request.json());
                return HttpResponse.json(bodies.length === 2 ? staleSelection : actionInProgress, { status: 409 });
            }),
        );
        const { wrapper, router } = await openApp(gamePath);
        await vi.waitFor(() => control(wrapper, 'Load board')).then((load) => load.trigger('click'));
        await vi.waitFor(() => control(wrapper, 'Solve'));
        await router.push(shopPath);
        await control(wrapper, 'Load shop').trigger('click');

        // Investigation and a pre-dispatch Buy failure leave the stats and selections usable.
        const buy = await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name));
        const stats = statValues(wrapper);
        await vi.waitFor(() => expect(reputationValues(wrapper)).toEqual([ '0.3 +0.2', '0 −0.4', '-0.2' ]));
        await control(wrapper, 'Investigate reputation').trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(actionInProgress.code));
        expect(buy.attributes()).not.toHaveProperty('disabled');
        expect(statValues(wrapper)).toEqual(stats);
        expect(reputationValues(wrapper)).toEqual([ '0.3 +0.2', '0 −0.4', '-0.2' ]);
        await buy.trigger('click');
        await vi.waitFor(() => expect(bodies).toHaveLength(1));
        await vi.waitFor(() => expect(buy.attributes()).not.toHaveProperty('disabled'));
        await router.push(gamePath);
        expect(control(wrapper, 'Solve').attributes()).not.toHaveProperty('disabled');

        // A stale offer retires only the shop snapshot. A later Solve leaves the fresh offer usable.
        await router.push(shopPath);
        await control(wrapper, 'Buy ' + offer.name).trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain('Load the shop again before buying.'));
        expect(wrapper.text()).toContain('Offers not loaded.');
        expect([ historyReads, captures ]).toEqual([ 1, 1 ]);
        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name));
        await router.push(gamePath);
        await control(wrapper, 'Solve').trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).toContain(solvedAd.message));
        expect(wrapper.text()).toContain('Board not loaded.');
        await router.push(shopPath);
        await control(wrapper, 'Buy ' + offer.name).trigger('click');
        await vi.waitFor(() => expect(bodies).toEqual([
                                                          { shopSnapshotId: offers.shopSnapshotId },
                                                          { shopSnapshotId: offers.shopSnapshotId },
                                                          { shopSnapshotId: nextOffers.shopSnapshotId },
                                                      ]));
        expect(historyReads).toBe(1);
    });

    it.each([
                {
                    result: 'restored eligibility',
                    response: () => HttpResponse.json(zeroLives),
                    eligible: true,
                },
                {
                    result: 'failed reconciliation',
                    response: () => HttpResponse.json(upstreamError, { status: 502 }),
                    eligible: false,
                },
            ])('rereads the session once on closed Buy with $result', async ({ response, eligible }) => {
        let reads = 0;
        let buys = 0;
        server.use(
            http.get(url, () => ++reads === 1 ? HttpResponse.json(startedSession) : response()),
            http.get(purchaseHistoryUrl, () => attemptsResponse()),
            http.post(buyUrl, () => {
                buys++;
                return HttpResponse.json(sessionClosed, { status: 409 });
            }),
        );
        const { router, wrapper } = await openApp(shopPath);
        await vi.waitFor(() => control(wrapper, 'Load shop')).then((load) => load.trigger('click'));
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name)).then((buy) => buy.trigger('click'));

        // A saved-session failure leaves stats and history visible while play is suspended.
        await vi.waitFor(() => {
            expect(wrapper.text()).toContain(eligible ? sessionClosed.code : upstreamError.code);
            expect(statValues(wrapper)[1]).toBe(String(eligible ? zeroLives.lives : startedSession.lives));
        });
        expect(wrapper.text()).toContain('1 unknown');
        expect(wrapper.findAll('button').some((button) => button.text() === 'Load shop')).toBe(eligible);
        await router.push(gamePath);
        expect(wrapper.findAll('button').some((button) => button.text() === 'Load board')).toBe(eligible);
        expect([ reads, buys ]).toEqual([ 2, 1 ]);
    });

    it('isolates a late Buy and its cleanup from the pending action on a different game', async () => {
        const oldBuy = Promise.withResolvers<void>();
        const newShop = Promise.withResolvers<void>();
        const otherUrl = 'http://localhost:5173/api/v1/games/' + otherSession.sessionId;
        server.use(
            http.post(buyUrl, async () => {
                await oldBuy.promise;
                return HttpResponse.json(boughtPotion);
            }),
            http.get(otherUrl, () => HttpResponse.json(otherSession)),
            http.get(otherUrl + '/shop', async () => {
                await newShop.promise;
                return HttpResponse.json(nextOffers);
            }),
        );

        // Let the old response arrive after abort to exercise the continuation guard.
        const fetch = globalThis.fetch;
        let oldResponse: Promise<Response> | undefined;
        vi.spyOn(globalThis, 'fetch').mockImplementation((target, init) => {
            if (String(target) === buyUrl) {
                oldResponse = fetch(target, { ...init, signal: undefined });
                return oldResponse;
            }
            return fetch(target, init);
        });

        const { router, wrapper } = await openApp(shopPath);
        await vi.waitFor(() => control(wrapper, 'Load shop')).then((load) => load.trigger('click'));
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name)).then((buy) => buy.trigger('click'));
        await vi.waitFor(() => expect(oldResponse).toBeDefined());

        await router.push('/games/' + otherSession.sessionId + '/shop');
        await vi.waitFor(() => control(wrapper, 'Load shop')).then((load) => load.trigger('click'));
        oldBuy.resolve();
        await oldResponse;
        await flushPromises();
        expect(statValues(wrapper)[4]).toBe(String(otherSession.score));
        expect(wrapper.text()).toContain('No saved purchases.');
        expect(wrapper.text()).not.toContain('Purchase succeeded.');
        expect(control(wrapper, 'Load shop').attributes()).toHaveProperty('disabled');
        newShop.resolve();
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name));
    });

    it('retries failed saved reads and keeps the last purchase history after a refresh failure', async () => {
        let historyReads = 0;
        let reputationReads = 0;
        server.use(
            http.get(purchaseHistoryUrl, () => {
                historyReads++;
                return historyReads === 2 ? HttpResponse.json(upstreamError, { status: 502 }) : attemptsResponse();
            }),
            http.get(reputationUrl, () => {
                reputationReads++;
                return reputationReads === 1
                       ? HttpResponse.json(upstreamError, { status: 502 })
                       : HttpResponse.json([ firstObservation ]);
            }),
            http.post(buyUrl, () => HttpResponse.json(boughtPotion)),
        );
        const { wrapper } = await openApp(shopPath);
        const retryReputation = await vi.waitFor(() => control(wrapper, 'Retry reputation history'));
        await retryReputation.trigger('click');
        await vi.waitFor(() => expect(reputationValues(wrapper)).toEqual([ '0.1', '0.4', '-0.2' ]));

        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name)).then((buy) => buy.trigger('click'));
        const retryPurchases = await vi.waitFor(() => control(wrapper, 'Retry purchase history'));
        expect(wrapper.text()).toContain('Observed gold spent: 12');
        await retryPurchases.trigger('click');
        await vi.waitFor(() => expect(wrapper.text()).not.toContain('Retry purchase history'));
        expect(wrapper.text()).toContain('1 unknown');
        expect([ historyReads, reputationReads ]).toEqual([ 3, 2 ]);
    });

    it.each([
        {
            failure: 'a pre-dispatch upstream error',
            response: () => HttpResponse.json(upstreamError, { status: 502 }),
            retainsSelections: true,
        },
        {
            failure: 'an ambiguous transport error',
            response: () => HttpResponse.error(),
            retainsSelections: false,
        },
    ])('handles $failure without retrying or refreshing history', async ({ response, retainsSelections }) => {
        let historyReads = 0;
        let buys = 0;
        server.use(
            http.get(purchaseHistoryUrl, () => {
                historyReads++;
                return attemptsResponse([]);
            }),
            http.post(buyUrl, () => {
                buys++;
                return response();
            }),
        );
        const { wrapper, router } = await openApp(gamePath);
        await vi.waitFor(() => control(wrapper, 'Load board')).then((load) => load.trigger('click'));
        await vi.waitFor(() => control(wrapper, 'Solve'));
        await router.push(shopPath);
        await control(wrapper, 'Load shop').trigger('click');
        await vi.waitFor(() => control(wrapper, 'Buy ' + offer.name)).then((buy) => buy.trigger('click'));

        // Without an attempt ID, only the ambiguous failure retires both local selections.
        await vi.waitFor(() => wrapper.get('[role="alert"]'));
        expect(wrapper.text().includes('Purchase outcome unknown.')).toBe(!retainsSelections);
        expect(wrapper.find('[aria-label="Buy ' + offer.name + '"]').exists()).toBe(retainsSelections);
        await router.push(gamePath);
        expect(wrapper.text().includes(boardSnapshot.messages[0].message)).toBe(retainsSelections);
        expect(statValues(wrapper)[2]).toBe(String(startedSession.gold));
        expect([ buys, historyReads ]).toEqual([ 1, 1 ]);
    });
});
