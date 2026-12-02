<script lang="ts" setup>
import { onMounted, ref } from 'vue';
import DomPager from '../../../core/ui/DomPager.vue';
import SavedSessionTable from '../../../features/session-history/SavedSessionTable.vue';
import { readSavedSessions } from '../../../features/session-history/sessionHistoryApi';
import type { SavedSessionPage } from '../../../features/session-history/sessionHistoryTypes';

const state = ref<'idle' | 'loading' | 'ready' | 'error'>('idle');
const lastPage = ref<SavedSessionPage>();
let requestedPage = 0;

async function load(page: number) {
    if (state.value === 'loading') {
        return;
    }

    requestedPage = page;
    state.value = 'loading';

    try {
        lastPage.value = await readSavedSessions(page);
        state.value = 'ready';
    } catch {
        state.value = 'error';
    }
}

function refresh() {
    if (state.value === 'ready' && lastPage.value) {
        void load(lastPage.value.page);
    }
}

function retry() {
    if (state.value === 'error') {
        void load(requestedPage);
    }
}

onMounted(() => load(0));
</script>

<template>
    <h1>History</h1>

    <div class="history-actions">
        <button :disabled="state !== 'ready'" type="button" @click="refresh">
            Refresh
        </button>
    </div>

    <p v-if="state === 'loading'" role="status">
        Loading saved sessions…
    </p>
    <div v-else-if="state === 'error'">
        <p role="alert">
            Could not load saved sessions.
        </p>
        <button type="button" @click="retry">
            Retry
        </button>
    </div>
    <template v-else-if="lastPage">
        <p v-if="lastPage.totalElements === 0" role="status">
            No sessions have been saved.
        </p>
        <p v-else-if="lastPage.items.length === 0" role="status">
            No saved sessions on this page.
        </p>
        <SavedSessionTable v-else :rows="lastPage.items" />

        <p v-if="lastPage.page < lastPage.totalPages">
            Page {{ lastPage.page + 1 }} of {{ lastPage.totalPages }} · {{ lastPage.totalElements }} saved sessions
        </p>
    </template>

    <DomPager
        :page="lastPage?.page ?? 0"
        :total-pages="lastPage?.totalPages ?? 0"
        :disabled="state !== 'ready'"
        class="pagination"
        label="Saved session pagination"
        @request-page="load"
    />
</template>

<style scoped>
.history-actions {
    display: flex;
    justify-content: flex-end;
}

.pagination {
    margin-block-start: 1rem;
}
</style>
