import { ref, watch } from 'vue';
import { readSolveHistory, type SolveAttempt } from '../gameApi';

export function useSolveHistory(sessionId: () => string) {
    const attempts = ref<SolveAttempt[] | null>(null);
    const loading = ref(false);
    const error = ref('');
    let request: AbortController | undefined;

    async function refresh() {
        // A solve can finish while the entry read is pending. Only the latest read can commit.
        request?.abort();
        const controller = new AbortController();
        const { signal } = controller;
        request = controller;
        loading.value = true;
        error.value = '';

        try {
            const savedAttempts = await readSolveHistory(sessionId(), signal);
            if (!signal.aborted) {
                attempts.value = savedAttempts;
            }
        } catch (failure) {
            if (!signal.aborted) {
                error.value = failure instanceof Error ? failure.message : 'Could not read solve history.';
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
        void refresh();
    }, { immediate: true, flush: 'sync' });

    return { attempts, loading, error, refresh };
}
