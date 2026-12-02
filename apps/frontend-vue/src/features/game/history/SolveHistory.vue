<script setup lang="ts">
import type { SolveAttempt } from '../gameTypes';

defineProps<{ attempts: SolveAttempt[] | null; loading: boolean; error: string }>();
defineEmits<{ retry: [] }>();

</script>

<template>
    <section aria-labelledby="solve-history-heading">
        <h2 id="solve-history-heading">
            Solve history
        </h2>

        <p v-if="loading" role="status">
            {{ attempts === null ? 'Loading solve history…' : 'Refreshing solve history…' }}
        </p>
        <div v-if="error">
            <p role="alert">
                Could not load solve history. {{ error }}
            </p>
            <button type="button" @click="$emit('retry')">
                Retry history
            </button>
        </div>

        <p v-if="attempts?.length === 0">No solve attempts yet.</p>
        <table v-if="attempts?.length" aria-labelledby="solve-history-heading">
            <thead>
            <tr>
                <th scope="col" class="compact">
                    Turn
                </th>
                <th scope="col">
                    Ad message
                </th>
                <th scope="col" class="compact">
                    Reward
                </th>
                <th scope="col" class="compact">
                    Lives
                </th>
            </tr>
            </thead>
            <tbody>
            <tr
                v-for="attempt in attempts"
                :key="attempt.attemptId"
                :class="{ success: attempt.success === true, loss: attempt.success === false }"
            >
                <td class="compact">
                    {{ attempt.after?.turn ?? '—' }}
                </td>
                <td class="message">
                    <span>{{ attempt.adMessage }}</span>
                    <span v-if="attempt.success === null" class="unknown-outcome">
                        Unknown outcome
                    </span>
                    <span v-else class="visually-hidden">
                        {{ attempt.success ? 'Success' : 'Game loss' }}
                    </span>
                </td>
                <td class="compact">
                    {{ attempt.reward }}
                </td>
                <td class="compact">
                    {{ attempt.after?.lives ?? '—' }}
                </td>
            </tr>
            </tbody>
        </table>
    </section>
</template>

<style scoped>
table {
    width: 100%;
    margin-block: 0.75rem;
    border-collapse: collapse;
    font-variant-numeric: tabular-nums;
    background: var(--dom-surface);
}

th,
td {
    padding: 0.35rem 0.65rem;
    text-align: start;
    vertical-align: top;
    border-bottom: 1px solid var(--dom-border);
}

.message {
    width: 100%;
    overflow-wrap: anywhere;
}

.compact {
    white-space: nowrap;
}

.success {
    background: #e4efe6;
}

.loss {
    background: #f8e6e2;
}

.unknown-outcome {
    display: block;
    font-size: 0.85rem;
}

.visually-hidden {
    position: absolute;
    overflow: hidden;
    width: 1px;
    height: 1px;
    clip-path: inset(50%);
    white-space: nowrap;
}
</style>
