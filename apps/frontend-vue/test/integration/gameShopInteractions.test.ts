import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    boardSnapshot,
    savedSession,
    solvedAd,
    staleSelection,
    startedSession,
    upstreamError,
} from '../fixtures/gameResponses';
import {
    boughtPotion,
    firstObservation,
    nextOffers,
    offer,
    offers,
    secondObservation,
} from '../fixtures/shopResponses';
import { server } from '../server';
import {
    attemptsResponse,
    buyUrl,
    control,
    gamePath,
    investigateUrl,
    mockGameAndShop,
    purchaseHistoryUrl,
    reputationUrl,
    reputationValues,
    shopPath,
    statValues,
    url,
} from '../support/gameShopScenario';
import { openApp } from '../support/openApp';

beforeEach(mockGameAndShop);

describe('shared board, shop, and reputation', () => {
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
});
