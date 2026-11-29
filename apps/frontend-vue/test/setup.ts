import { enableAutoUnmount } from '@vue/test-utils';
import { afterAll, afterEach, beforeAll, expect, vi } from 'vitest';
import { server } from './server';

const unhandledRequests: string[] = [];
enableAutoUnmount(afterEach);

beforeAll(() => {
    server.listen({
                      onUnhandledRequest(request, print) {
                          unhandledRequests.push(request.method + ' ' + request.url);
                          print.error();
                      },
                  });
});

afterEach(() => {
    vi.restoreAllMocks();
    server.resetHandlers();
    expect(unhandledRequests.splice(0)).toEqual([]);
});

afterAll(() => server.close());
