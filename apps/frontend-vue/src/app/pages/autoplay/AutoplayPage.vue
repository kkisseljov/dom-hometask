<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import AutoplayProfileSelect from '../../../features/autoplay/AutoplayProfileSelect.vue';
import AutoplayRunOutput from '../../../features/autoplay/AutoplayRunOutput.vue';
import AutoplayRunSummary from '../../../features/autoplay/AutoplayRunSummary.vue';
import { readAutoplayProfiles, startAutoplay } from '../../../features/autoplay/autoplayApi';
import type { AutoplaySummary } from '../../../features/autoplay/autoplayTypes';

const profiles = ref<string[]>([]);
const profileState = ref<'loading' | 'ready' | 'error'>('loading');
const selectedProfile = ref('');
const pending = ref(false);
const messages = ref<string[]>([]);
const summary = ref<AutoplaySummary | null>(null);
const runError = ref('');
const lifetime = new AbortController();
const canStart = computed(() => !pending.value && profiles.value.includes(selectedProfile.value));

onMounted(async () => {
    const { signal } = lifetime;
    try {
        const keys = await readAutoplayProfiles(signal);
        if (!signal.aborted) {
            profiles.value = keys;
            profileState.value = 'ready';
        }
    } catch {
        if (!signal.aborted) {
            profileState.value = 'error';
        }
    }
});

onBeforeUnmount(() => lifetime.abort());

async function start() {
    const { signal } = lifetime;
    if (signal.aborted || !canStart.value) {
        return;
    }

    pending.value = true;
    messages.value = [];
    summary.value = null;
    runError.value = '';

    try {
        const result = await startAutoplay(selectedProfile.value, signal, (line) => {
            if (!signal.aborted) {
                messages.value.push(line);
            }
        });
        if (!signal.aborted) {
            summary.value = result;
        }
    } catch (error) {
        if (!signal.aborted) {
            runError.value = error instanceof Error ? error.message : 'Could not start automated play.';
        }
    } finally {
        if (!signal.aborted) {
            pending.value = false;
        }
    }
}
</script>

<template>
    <h1>Automated play</h1>

    <p v-if="profileState === 'loading'" role="status">
        Loading automated play profiles…
    </p>
    <p v-else-if="profileState === 'error'" role="alert">
        Could not load automated play profiles. Reopen this page to try again.
    </p>
    <p v-else-if="profiles.length === 0" role="status">
        No automated play profiles are available.
    </p>
    <form v-else @submit.prevent="start">
        <AutoplayProfileSelect v-model="selectedProfile" :profiles="profiles" :disabled="pending" />
        <button type="submit" :disabled="!canStart" :class="{ waiting: pending }">
            Start
        </button>
    </form>

    <p v-if="pending" role="status">
        Automated play is running…
    </p>
    <p v-if="runError" role="alert">
        {{ runError }}
    </p>

    <AutoplayRunOutput v-if="pending || messages.length" :messages="messages" />
    <AutoplayRunSummary v-if="summary" :summary="summary" />
</template>

<style scoped>
form {
    display: flex;
    flex-wrap: wrap;
    align-items: flex-end;
    gap: 0.75rem;
}

button.waiting:disabled {
    cursor: wait;
}

</style>
