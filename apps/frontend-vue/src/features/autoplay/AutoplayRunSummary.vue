<script setup lang="ts">
import { computed } from 'vue';
import type { AutoplaySummary } from './autoplayTypes';

const props = defineProps<{ summary: AutoplaySummary }>();

const summaryFields = computed(() => {
    const result = props.summary;
    const fields = [
        { label: 'Session ID', value: result.sessionId },
        { label: 'Stop reason', value: result.stopReason },
        { label: 'Lives', value: result.stats?.lives },
        { label: 'Gold', value: result.stats?.gold },
        { label: 'Level', value: result.stats?.level },
        { label: 'Score', value: result.stats?.score },
        { label: 'High score', value: result.stats?.highScore },
        { label: 'Turn', value: result.stats?.turn },
        { label: 'First target turn', value: result.firstTargetTurn },
    ];
    return fields.filter(({ value }) => value !== null && value !== undefined);
});
</script>

<template>
    <section aria-labelledby="autoplay-summary-heading" class="run-summary" tabindex="0">
        <h2 id="autoplay-summary-heading">
            Final summary
        </h2>
        <p v-if="summary.stopReason === 'RUN_IN_PROGRESS'" role="status">
            Another automated run is active. Try again after it ends.
        </p>
        <dl>
            <div v-for="{ label, value } in summaryFields" :key="label">
                <dt>{{ label }}</dt>
                <dd>{{ value }}</dd>
            </div>
        </dl>
    </section>
</template>

<style scoped>
dl {
    display: flex;
    flex-wrap: wrap;
    gap: 0.75rem 1.5rem;
    padding: 0.75rem;
    overflow-wrap: anywhere;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
}

dl div {
    min-width: 0;
}

dt {
    font-size: 0.85rem;
}

dd {
    margin: 0.1rem 0 0;
    font-weight: 650;
}
</style>
