<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import MissionDifficultyTable from '../../../features/analytics/MissionDifficultyTable.vue';
import { readMissionDifficulties } from '../../../features/analytics/missionDifficultyApi';
import type { MissionDifficulty } from '../../../features/analytics/missionDifficultyTypes';

const rows = ref<MissionDifficulty[]>([]);
const state = ref<'loading' | 'ready' | 'error'>('loading');
let request: AbortController | undefined;

async function load() {
    request?.abort();
    request = new AbortController();
    const { signal } = request;
    state.value = 'loading';

    try {
        const result = await readMissionDifficulties(signal);
        if (!signal.aborted) {
            rows.value = result;
            state.value = 'ready';
        }
    } catch {
        if (!signal.aborted) {
            state.value = 'error';
        }
    }
}

onMounted(load);
onBeforeUnmount(() => request?.abort());
</script>

<template>
    <h1>Analytics</h1>

    <p v-if="state === 'loading'" role="status">
        Loading mission difficulties…
    </p>
    <div v-else-if="state === 'error'">
        <p role="alert">
            Could not load mission difficulties.
        </p>
        <button type="button" @click="load">
            Retry
        </button>
    </div>
    <p v-else-if="rows.length === 0" role="status">
        No mission difficulties have been saved.
    </p>
    <MissionDifficultyTable v-else :rows="rows" />
</template>
