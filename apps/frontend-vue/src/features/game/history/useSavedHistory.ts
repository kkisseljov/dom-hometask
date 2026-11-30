import { ref, shallowRef, watch } from 'vue';

export function useSavedHistory<T>(
    sessionId: () => string,
    read: (id: string, signal: AbortSignal) => Promise<T[]>,
    shouldRead: () => boolean = () => true,
) {
    const attempts = shallowRef<T[] | null>(null);
    const loading = ref(false);
    const error = ref('');
    let request: AbortController | undefined;

    async function refresh() {
        // An action can finish while the entry read is pending. Only the latest read can commit.
        request?.abort();
        const controller = new AbortController();
        const { signal } = controller;
        request = controller;
        loading.value = true;
        error.value = '';

        try {
            const savedAttempts = await read(sessionId(), signal);
            if (!signal.aborted) {
                attempts.value = savedAttempts;
            }
        } catch (failure) {
            if (!signal.aborted) {
                error.value = failure instanceof Error ? failure.message : 'Could not read saved history.';
            }
        } finally {
            if (!signal.aborted) {
                loading.value = false;
            }
        }
    }

    watch(sessionId, (_id, _previous, onCleanup) => {
        onCleanup(() => request?.abort());
        attempts.value = null;
        loading.value = false;
        error.value = '';
        if (shouldRead()) {
            void refresh();
        }
    }, { immediate: true, flush: 'sync' });

    watch(shouldRead, (enabled) => {
        if (enabled && !loading.value && !attempts.value && !error.value) {
            void refresh();
        }
    });

    return { attempts, loading, error, refresh };
}
