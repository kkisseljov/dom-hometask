import { flushPromises } from '@vue/test-utils';
import { http, HttpResponse } from 'msw';
import { beforeEach, expect, it, vi } from 'vitest';
import { server } from '../../../../test/server';
import { openApp } from '../../../../test/support/openApp';

const profilesUrl = 'http://localhost:5173/api/v1/autoplay/profiles';
const runsUrl = 'http://localhost:5173/api/v1/autoplay/runs';
const profiles = [ 'random-with-shop-v2', 'random-with-healing-v1' ];
const decision = 'DECISION SOLVE_MISSION ad="shield" reason="café <dragon>"';
const result = 'RESULT SOLVE_MISSION COMPLETED | turn=37 lives=0 score=1052';
const finalSummary = {
    sessionId: '00000000-0000-4000-8000-000000000033',
    profile: profiles[1],
    stopReason: 'NO_LIVES',
    stats: {
        lives: 0,
        gold: 253,
        level: 4,
        score: 1052,
        highScore: 1098,
        turn: 37,
    },
    firstTargetTurn: 32,
};
const busySummary = {
    sessionId: null,
    profile: profiles[1],
    stopReason: 'RUN_IN_PROGRESS',
    stats: null,
    firstTargetTurn: null,
};
const textHeaders = { 'Content-Type': 'text/plain; charset=UTF-8' };
const utf8 = new TextEncoder();

function summaryLine(summary: typeof finalSummary | typeof busySummary): string {
    return 'SUMMARY ' + JSON.stringify(summary) + '\n';
}

function controlledRun() {
    let controller: ReadableStreamDefaultController<Uint8Array>;
    const source: UnderlyingDefaultSource<Uint8Array> = {
        start(streamController) {
            controller = streamController;
        },
    };
    const body = new ReadableStream<Uint8Array>(source);

    return {
        response: () => new HttpResponse(body, { headers: textHeaders }),
        sendBytes: (bytes: Uint8Array) => controller.enqueue(bytes),
        sendText: (line: string) => controller.enqueue(utf8.encode(line)),
        close: () => controller.close(),
    };
}

beforeEach(() => {
    server.use(http.get(profilesUrl, () => HttpResponse.json(profiles)));
});

it('opens Automated play from Home and streams complete UTF-8 lines before the final summary', async () => {
    const stream = controlledRun();
    const requests: { contentType: string | null; body: unknown }[] = [];
    const streamingRunHandler = http.post(runsUrl, async ({ request }) => {
        requests.push({ contentType: request.headers.get('Content-Type'), body: await request.json() });
        return stream.response();
    });
    server.use(streamingRunHandler);

    // Load profiles in registry order without launching from navigation or selection.
    const { router, wrapper } = await openApp('/');
    const autoplay = wrapper.get('main a[href="/autoplay"]');
    expect(autoplay.text()).toBe('Automated play');
    await autoplay.trigger('click');
    const profileControl = await vi.waitFor(() => wrapper.get('select'));
    expect(router.currentRoute.value.path).toBe('/autoplay');
    expect(wrapper.get('h1').text()).toBe('Automated play');
    expect(wrapper.get('label').attributes('for')).toBe(profileControl.attributes('id'));
    const options = profileControl.findAll('option:not(:disabled)').map((option) => option.text());
    expect(options).toEqual(profiles);
    const start = wrapper.get('button');
    expect(start.attributes()).toHaveProperty('disabled');
    await profileControl.setValue(profiles[1]);
    expect(requests).toEqual([]);

    // Submit twice in the same tick to exercise the guard before the button is disabled.
    const form = wrapper.get('form');
    await Promise.all([ form.trigger('submit'), form.trigger('submit') ]);
    await vi.waitFor(() => {
        expect(requests).toEqual([ { contentType: 'application/json', body: { profile: profiles[1] } } ]);
    });
    expect(start.attributes()).toHaveProperty('disabled');

    // Divide the two-byte character and withhold the line feed until a third chunk.
    const decisionBytes = utf8.encode(decision);
    const split = decisionBytes.indexOf(0xc3) + 1;
    stream.sendBytes(decisionBytes.subarray(0, split));
    stream.sendBytes(decisionBytes.subarray(split));
    await flushPromises();
    expect(wrapper.get('pre').element.textContent).toBe('');
    stream.sendText('\n');
    await vi.waitFor(() => expect(wrapper.get('pre').element.textContent).toBe(decision));

    expect(wrapper.find('.run-summary').exists()).toBe(false);
    await start.trigger('click');
    await flushPromises();
    expect(requests).toHaveLength(1);

    // Render the result line while the terminal JSON is split and the response stays open.
    const terminal = summaryLine(finalSummary);
    stream.sendText(result + '\n' + terminal.slice(0, 40));
    const expectedOutput = decision + '\n' + result;
    await vi.waitFor(() => expect(wrapper.get('pre').element.textContent).toBe(expectedOutput));
    expect(wrapper.find('.run-summary').exists()).toBe(false);
    stream.sendText(terminal.slice(40));
    stream.close();

    // Read each summary value under its label, including the reported zero lives.
    const summary = await vi.waitFor(() => wrapper.get('.run-summary'));
    const fields = summary.findAll('dl div').map((field) => [ field.get('dt').text(), field.get('dd').text() ]);
    const expectedFields = [
        [ 'Session ID', finalSummary.sessionId ],
        [ 'Stop reason', finalSummary.stopReason ],
        [ 'Lives', String(finalSummary.stats.lives) ],
        [ 'Gold', String(finalSummary.stats.gold) ],
        [ 'Level', String(finalSummary.stats.level) ],
        [ 'Score', String(finalSummary.stats.score) ],
        [ 'High score', String(finalSummary.stats.highScore) ],
        [ 'Turn', String(finalSummary.stats.turn) ],
        [ 'First target turn', String(finalSummary.firstTargetTurn) ],
    ];
    expect(fields).toEqual(expectedFields);
    expect(wrapper.get('pre').element.textContent).toBe(expectedOutput);
    expect(start.attributes()).not.toHaveProperty('disabled');
    expect(requests).toHaveLength(1);
});

const incompleteEndings = [
    { ending: 'EOF', tail: '' },
    { ending: 'an unreadable terminal JSON line', tail: 'SUMMARY {"sessionId":\n' },
];

it.each(incompleteEndings)('keeps output and reports an incomplete run after $ending', async ({ tail }) => {
    const stream = controlledRun();
    let posts = 0;
    const incompleteRunHandler = http.post(runsUrl, () => {
        posts++;
        return stream.response();
    });
    server.use(incompleteRunHandler);

    // Show a real streamed line before the failure.
    const { wrapper } = await openApp('/autoplay');
    const control = await vi.waitFor(() => wrapper.get('select'));
    await control.setValue(profiles[1]);
    await wrapper.get('form').trigger('submit');
    stream.sendText(decision + '\n');
    await vi.waitFor(() => expect(wrapper.get('pre').element.textContent).toBe(decision));

    // The failed finish preserves the decision and leaves the next launch to the player.
    stream.sendText(tail);
    stream.close();
    await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toContain('incomplete'));
    expect(wrapper.get('pre').element.textContent).toBe(decision);
    expect(wrapper.find('.run-summary').exists()).toBe(false);
    expect(wrapper.get('button').attributes()).not.toHaveProperty('disabled');
    expect(posts).toBe(1);
});

it('shows a competing-run summary and omits unavailable values', async () => {
    const competingRunHandler = http.post(runsUrl, () => {
        return new HttpResponse(summaryLine(busySummary), { headers: textHeaders });
    });
    server.use(competingRunHandler);

    const { wrapper } = await openApp('/autoplay');
    const control = await vi.waitFor(() => wrapper.get('select'));
    await control.setValue(profiles[1]);
    await wrapper.get('form').trigger('submit');

    const summary = await vi.waitFor(() => wrapper.get('.run-summary'));
    expect(summary.get('[role="status"]').text()).toContain('Another automated run is active');
    expect(summary.get('[role="status"]').text()).toContain('Try again');
    const values = summary.findAll('dd').map((field) => field.text());
    expect(values).toEqual([ busySummary.stopReason ]);
    expect(wrapper.find('pre').exists()).toBe(false);
    expect(wrapper.get('button').attributes()).not.toHaveProperty('disabled');
});

const launchFailures = [
    {
        name: 'HTTP 400 UNKNOWN_PROFILE',
        response: () => HttpResponse.json({ code: 'UNKNOWN_PROFILE' }, { status: 400 }),
        feedback: 'no longer recognizes this profile',
    },
    {
        name: 'HTTP 400 INVALID_REQUEST',
        response: () => HttpResponse.json({ code: 'INVALID_REQUEST' }, { status: 400 }),
        feedback: 'rejected the run request',
    },
    {
        name: 'HTTP 502',
        response: () => new HttpResponse(null, { status: 502 }),
        feedback: 'Spring returned HTTP 502',
    },
    {
        name: 'transport failure',
        response: () => HttpResponse.error(),
        feedback: 'Could not connect to Spring to start automated play',
    },
];

it.each(launchFailures)('explains $name and allows another explicit launch', async ({ response, feedback }) => {
    let posts = 0;
    const rejectedRunHandler = http.post(runsUrl, () => {
        posts++;
        return response();
    });
    server.use(rejectedRunHandler);

    const { wrapper } = await openApp('/autoplay');
    const control = await vi.waitFor(() => wrapper.get('select'));
    await control.setValue(profiles[1]);
    await wrapper.get('form').trigger('submit');

    await vi.waitFor(() => expect(wrapper.get('[role="alert"]').text()).toContain(feedback));
    expect(wrapper.find('pre').exists()).toBe(false);
    expect(wrapper.find('.run-summary').exists()).toBe(false);
    expect(wrapper.get('button').attributes()).not.toHaveProperty('disabled');
    expect(posts).toBe(1);
});

it('aborts on departure and keeps a reopened run isolated from late stream data', async () => {
    const oldRun = controlledRun();
    const newRun = controlledRun();
    let posts = 0;
    let oldSignal: AbortSignal | undefined;
    const staggeredRunHandler = http.post(runsUrl, ({ request }) => {
        if (posts++ === 0) {
            oldSignal = request.signal;
            return oldRun.response();
        }
        return newRun.response();
    });
    server.use(staggeredRunHandler);

    // Leave after Spring sends its first line and verify the actual request signal aborts.
    const { router, wrapper } = await openApp('/autoplay');
    const initialControl = await vi.waitFor(() => wrapper.get('select'));
    await initialControl.setValue(profiles[1]);
    await wrapper.get('form').trigger('submit');
    oldRun.sendText(decision + '\n');
    await vi.waitFor(() => expect(wrapper.get('pre').element.textContent).toBe(decision));
    await router.push('/');
    expect(oldSignal?.aborted).toBe(true);

    // Release the departed run's remaining bytes while the new route has a pending run.
    await router.push('/autoplay');
    const newControl = await vi.waitFor(() => wrapper.get('select'));
    expect(wrapper.find('pre').exists()).toBe(false);
    await newControl.setValue(profiles[1]);
    await wrapper.get('form').trigger('submit');
    newRun.sendText('START new-run\n');
    await vi.waitFor(() => expect(wrapper.get('pre').element.textContent).toBe('START new-run'));
    oldRun.sendText(result + '\n' + summaryLine(finalSummary));
    oldRun.close();
    await flushPromises();

    expect(wrapper.get('pre').element.textContent).toBe('START new-run');
    expect(wrapper.find('.run-summary').exists()).toBe(false);
    expect(wrapper.find('[role="alert"]').exists()).toBe(false);
    expect(wrapper.get('button').attributes()).toHaveProperty('disabled');

    // Only the reopened run can finish the current page.
    newRun.sendText(summaryLine(busySummary));
    newRun.close();
    await vi.waitFor(() => expect(wrapper.get('.run-summary dd').text()).toBe(busySummary.stopReason));
    expect(wrapper.get('button').attributes()).not.toHaveProperty('disabled');
    expect(posts).toBe(2);
});

it('reads profiles on direct entry without launching', async () => {
    const gate = Promise.withResolvers<void>();
    let reads = 0;
    const delayedProfilesHandler = http.get(profilesUrl, async () => {
        reads++;
        await gate.promise;
        return HttpResponse.json(profiles);
    });
    server.use(delayedProfilesHandler);

    const { wrapper } = await openApp('/autoplay');
    expect(wrapper.get('[role="status"]').text()).toContain('Loading');
    expect(wrapper.find('button').exists()).toBe(false);
    gate.resolve();

    const control = await vi.waitFor(() => wrapper.get('select'));
    expect(control.findAll('option:not(:disabled)')).toHaveLength(profiles.length);
    expect(wrapper.get('button').attributes()).toHaveProperty('disabled');
    expect(reads).toBe(1);
});

const unavailableProfileReads = [
    {
        state: 'empty',
        response: () => HttpResponse.json([]),
        selector: '[role="status"]',
        feedback: 'No automated play profiles',
    },
    {
        state: 'failed',
        response: () => new HttpResponse(null, { status: 503 }),
        selector: '[role="alert"]',
        feedback: 'Could not load automated play profiles',
    },
];

it.each(unavailableProfileReads)(
    'explains an $state profile read without offering Start',
    async ({ response, selector, feedback }) => {
        const unavailableProfilesHandler = http.get(profilesUrl, response);
        server.use(unavailableProfilesHandler);

        const { wrapper } = await openApp('/autoplay');
        await vi.waitFor(() => expect(wrapper.get(selector).text()).toContain(feedback));
        expect(wrapper.find('button').exists()).toBe(false);
    },
);
