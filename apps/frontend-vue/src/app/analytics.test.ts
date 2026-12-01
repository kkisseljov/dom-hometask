import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { expect, it, vi } from 'vitest';
import { missionDifficulties } from '../../test/fixtures/missionDifficultyResponses';
import { server } from '../../test/server';
import { openApp } from '../../test/support/openApp';

const analyticsUrl = 'http://localhost:5173/api/v1/analytics/mission-difficulties';

it('reads Analytics through navigation and on fresh direct entry', async () => {
    const gate = Promise.withResolvers<void>();
    const requests: string[] = [];
    const populatedDifficultyHandler = http.get(analyticsUrl, async ({ request }) => {
        requests.push(request.method + ' ' + request.url);
        await gate.promise;
        return HttpResponse.json(missionDifficulties);
    });
    server.use(populatedDifficultyHandler);

    // Keep the first response pending to distinguish loading from empty.
    const { router, wrapper } = await openApp('/');
    await wrapper.get('nav a[href="/analytics"]').trigger('click');
    await vi.waitFor(() => expect(requests).toEqual([ 'GET ' + analyticsUrl ]));
    expect(router.currentRoute.value.path).toBe('/analytics');
    expect(wrapper.get('nav a[aria-current="page"]').text()).toBe('Analytics');
    expect(wrapper.get('[role="status"]').text()).toContain('Loading');
    expect(wrapper.find('table').exists()).toBe(false);

    // Rank raw estimates even when they round to the same percentage, preserving exact ties.
    gate.resolve();
    await vi.waitFor(() => expect(wrapper.findAll('tbody tr')).toHaveLength(missionDifficulties.length));
    const actualRows = wrapper.findAll('tbody tr').map((row) => row.findAll('th, td').map((cell) => cell.text()));
    const [
        gamble,
        impossible,
        routine,
        walkInThePark,
        zest,
        easy,
    ] = missionDifficulties;
    const displayOrder = [
        { row: routine, estimate: '100%' },
        { row: easy, estimate: '13%' },
        { row: gamble, estimate: '13%' },
        { row: zest, estimate: '13%' },
        { row: impossible, estimate: '0%' },
        { row: walkInThePark, estimate: 'No estimate' },
    ];
    const expectedRows = displayOrder.map(({ row, estimate }) => [
        row.label,
        String(row.successCount),
        String(row.failureCount),
        String(row.unknownCount),
        estimate,
    ]);
    expect(actualRows).toEqual(expectedRows);
    expect(wrapper.get('caption').text()).toBe('Mission difficulties');
    const headers = wrapper.findAll('thead th').map((header) => header.text());
    const expectedHeaders = [
        'Difficulty',
        'Successes',
        'Failures',
        'Unknown outcomes',
        'Estimated success rate',
    ];
    expect(headers).toEqual(expectedHeaders);
    expect(requests).toEqual([ 'GET ' + analyticsUrl ]);

    // A new app at the same URL reads the saved rows again.
    wrapper.unmount();
    const reloaded = await openApp('/analytics');
    await vi.waitFor(() => expect(reloaded.wrapper.findAll('tbody tr')).toHaveLength(missionDifficulties.length));
    expect(requests).toEqual([ 'GET ' + analyticsUrl, 'GET ' + analyticsUrl ]);
});

it('shows the empty result after a successful read', async () => {
    const emptyDifficultyHandler = http.get(analyticsUrl, () => HttpResponse.json([]));
    server.use(emptyDifficultyHandler);

    const { wrapper } = await openApp('/analytics');
    await vi.waitFor(() => {
        expect(wrapper.get('[role="status"]').text()).toBe('No mission difficulties have been saved.');
    });
    expect(wrapper.find('table').exists()).toBe(false);
    expect(wrapper.find('[role="alert"]').exists()).toBe(false);
});

const failedReadCases = [
    { scenario: 'HTTP failure', response: () => HttpResponse.json({}, { status: 503 }) },
    { scenario: 'invalid JSON', response: () => HttpResponse.text('invalid JSON') },
    { scenario: 'wrapped rows', response: () => HttpResponse.json({ rows: missionDifficulties }) },
    {
        scenario: 'missing calculation time field',
        response: () => HttpResponse.json([ { ...missionDifficulties[0], calculatedAt: undefined } ]),
    },
    {
        scenario: 'invalid estimate',
        response: () => HttpResponse.json([ { ...missionDifficulties[0], estimatedProbability: 1.5 } ]),
    },
    {
        scenario: 'invalid timestamp',
        response: () => {
            const invalidRow = { ...missionDifficulties[0], calculatedAt: '2026-02-30T10:00:00Z' };
            return HttpResponse.json([ invalidRow ]);
        },
    },
];

it.each(failedReadCases)('retries the saved read after $scenario', async ({ response }) => {
    const gate = Promise.withResolvers<void>();
    const requests: string[] = [];
    const retryDifficultyHandler = http.get(analyticsUrl, async ({ request }) => {
        requests.push(request.method + ' ' + request.url);
        if (requests.length === 1) {
            return response();
        }
        await gate.promise;
        return HttpResponse.json(missionDifficulties);
    });
    server.use(retryDifficultyHandler);

    // A failed read offers a retry without displaying rows.
    const { wrapper } = await openApp('/analytics');
    await vi.waitFor(() => {
        expect(wrapper.get('[role="alert"]').text()).toBe('Could not load mission difficulties.');
    });
    const retry = wrapper.get('button');
    expect(retry.text()).toBe('Retry');
    expect(wrapper.find('table').exists()).toBe(false);

    // Retry clears the error immediately and repeats the same GET.
    await retry.trigger('click');
    expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    expect(wrapper.get('[role="status"]').text()).toContain('Loading');
    gate.resolve();
    await vi.waitFor(() => expect(wrapper.findAll('tbody tr')).toHaveLength(missionDifficulties.length));
    expect(requests).toEqual([ 'GET ' + analyticsUrl, 'GET ' + analyticsUrl ]);
});

it('ignores a pending read when leaving and reopening Analytics', async () => {
    const gate = Promise.withResolvers<void>();
    const received = Promise.withResolvers<void>();
    const obsoleteDifficultyHandler = http.get(analyticsUrl, async () => {
        received.resolve();
        await gate.promise;
        return HttpResponse.json(missionDifficulties);
    });
    const emptyDifficultyHandler = http.get(analyticsUrl, () => HttpResponse.json([]));
    server.use(obsoleteDifficultyHandler);
    const interceptedFetch = globalThis.fetch;
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockImplementation((input, init) => {
        return interceptedFetch(input, { ...init, signal: undefined });
    });

    // Leave the route while its first read is pending, then open a fresh read.
    const { router, wrapper } = await openApp('/analytics');
    await received.promise;
    const signal = fetchSpy.mock.calls[0][1]?.signal;
    const pendingResponse = fetchSpy.mock.results[0].value;
    await router.push('/history');
    expect(signal?.aborted).toBe(true);
    server.use(emptyDifficultyHandler);
    await router.push('/analytics');
    await vi.waitFor(() => expect(wrapper.get('[role="status"]').text()).toContain('No mission difficulties'));

    // The first request cannot replace the new empty result.
    gate.resolve();
    expect((await pendingResponse).status).toBe(200);
    await flushPromises();
    expect(wrapper.get('[role="status"]').text()).toBe('No mission difficulties have been saved.');
    expect(wrapper.find('table').exists()).toBe(false);
});
