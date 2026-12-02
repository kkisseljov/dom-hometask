import type { VueWrapper } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { expect } from 'vitest';
import { boardSnapshot, startedSession } from '../fixtures/gameResponses';
import { offer, offers, purchaseHistory } from '../fixtures/shopResponses';
import { server } from '../server';
import { emptyHistoryHandler } from './gameHandlers';

export const gamePath = '/games/' + startedSession.sessionId;
export const shopPath = gamePath + '/shop';
export const url = 'http://localhost:5173/api/v1' + gamePath;
export const buyUrl = url + '/shop/buy/' + encodeURIComponent(offer.id);
export const reputationUrl = url + '/reputation/history';
export const investigateUrl = url + '/investigate/reputation';
export const purchaseHistoryUrl = url + '/shop/history';

export function attemptsResponse(attempts = purchaseHistory) {
    return HttpResponse.json({ sessionId: startedSession.sessionId, attempts });
}

export function control(wrapper: VueWrapper, label: string) {
    const found = wrapper.findAll('button, a').find((element) => {
        return (element.attributes('aria-label') ?? element.text()) === label;
    });
    expect(found, label).toBeDefined();
    return found!;
}

export function statValues(wrapper: VueWrapper) {
    const fields = wrapper.get('[aria-label="Saved game stats"]').findAll('dd');
    return fields.map((value) => value.text().split(/\s/)[0]);
}

export function reputationValues(wrapper: VueWrapper) {
    return wrapper.get('[aria-label="Latest reputation"]').findAll('dd').map((value) => value.text());
}

export function mockGameAndShop() {
    server.use(
        emptyHistoryHandler,
        http.get(url, () => HttpResponse.json(startedSession)),
        http.get(url + '/messages', () => HttpResponse.json(boardSnapshot)),
        http.get(url + '/shop', () => HttpResponse.json(offers)),
    );
}
