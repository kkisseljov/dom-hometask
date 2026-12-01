<script setup lang="ts">
import { computed } from 'vue';
import type { MissionDifficulty } from './missionDifficultyApi';

const props = defineProps<{ rows: MissionDifficulty[] }>();

// Valid estimates are nonnegative, so -1 places missing estimates last in the stable sort.
const sortedRows = computed(() => {
    return [ ...props.rows ].sort((left, right) => {
        return (right.estimatedProbability ?? -1) - (left.estimatedProbability ?? -1);
    });
});

const percentage = new Intl.NumberFormat('en', {
    style: 'percent',
    maximumFractionDigits: 0,
    signDisplay: 'never',
});

function formatEstimate(estimate: number | null): string {
    return estimate === null ? 'No estimate' : percentage.format(estimate);
}
</script>

<template>
    <div class="table-region" role="region" aria-labelledby="mission-difficulty-caption" tabindex="0">
        <table>
            <caption id="mission-difficulty-caption">
                Mission difficulties
            </caption>
            <thead>
            <tr>
                <th scope="col">Difficulty</th>
                <th scope="col">Successes</th>
                <th scope="col">Failures</th>
                <th scope="col">Unknown outcomes</th>
                <th scope="col">Estimated success rate</th>
            </tr>
            </thead>
            <tbody>
            <tr v-for="row in sortedRows" :key="row.label">
                <th scope="row">
                    {{ row.label }}
                </th>
                <td>{{ row.successCount }}</td>
                <td>{{ row.failureCount }}</td>
                <td>{{ row.unknownCount }}</td>
                <td>{{ formatEstimate(row.estimatedProbability) }}</td>
            </tr>
            </tbody>
        </table>
    </div>
</template>

<style scoped>
.table-region {
    overflow-x: auto;
}

table {
    width: 100%;
    border-collapse: collapse;
    background: var(--dom-surface);
}

caption {
    padding-block: 0.5rem;
    font-weight: 600;
    text-align: left;
}

th,
td {
    padding: 0.75rem;
    border-bottom: 1px solid var(--dom-border);
    text-align: left;
}

tbody th {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
}

td {
    white-space: nowrap;
}
</style>
