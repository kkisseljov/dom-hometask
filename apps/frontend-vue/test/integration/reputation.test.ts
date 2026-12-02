import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
    boardSnapshot,
    nextBoardSnapshot,
    savedSession,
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
    thirdObservation,
} from '../fixtures/shopResponses';
import { server } from '../server';
import {
    buyUrl,
    control,
    gamePath,
    investigateUrl,
    mockGameAndShop,
    reputationUrl,
    reputationValues,
    shopPath,
    statValues,
    url,
} from '../support/gameShopScenario';
import { openApp } from '../support/openApp';

beforeEach(mockGameAndShop);

describe('reputation investigation', () => {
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
});
