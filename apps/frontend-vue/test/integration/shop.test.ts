import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    boardSnapshot,
    nextBoardSnapshot,
    otherSession,
    sessionClosed,
    startedSession,
    upstreamError,
} from '../fixtures/gameResponses';
import {
    boughtPotion,
    nextOffers,
    offer,
    offers,
    purchase,
} from '../fixtures/shopResponses';
import { server } from '../server';
import {
    attemptsResponse,
    buyUrl,
    control,
    gamePath,
    mockGameAndShop,
    purchaseHistoryUrl,
    shopPath,
    statValues,
    url,
} from '../support/gameShopScenario';
import { openApp } from '../support/openApp';

const zeroLives = { ...startedSession, lives: 0, gold: 3 };

beforeEach(mockGameAndShop);

describe('shop and purchases', () => {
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
