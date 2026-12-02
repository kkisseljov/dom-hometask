<script setup lang="ts">
import { computed } from 'vue';
import DomStatDelta from '../../../core/ui/DomStatDelta.vue';
import type { ReputationObservation } from './reputationTypes';

const props = defineProps<{
    observations: ReputationObservation[];
    loading: boolean;
    error: string;
    eligible: boolean;
    busy: boolean;
    investigating: boolean;
    recorded: boolean;
    investigationError: string;
}>();
defineEmits<{ retry: []; investigate: [] }>();

const fields = [
    { key: 'people', label: 'People' },
    { key: 'state', label: 'State' },
    { key: 'underworld', label: 'Underworld' },
] as const;
const latest = computed(() => props.observations.at(-1));
const previous = computed(() => props.observations.at(-2));

function displayPrecision(value: number) {
    return Number(value.toPrecision(12));
}
</script>

<template>
    <section class="reputation" aria-labelledby="reputation-heading">
        <h2 id="reputation-heading">
            Reputation
        </h2>

        <p v-if="loading" role="status">
            Loading reputation history…
        </p>
        <p v-if="error" role="alert">
            {{ error }}
            <button type="button" @click="$emit('retry')">
                Retry reputation history
            </button>
        </p>

        <dl v-if="latest" aria-label="Latest reputation" aria-live="polite">
            <div v-for="{ key, label } in fields" :key="key">
                <dt>{{ label }}</dt>
                <dd>
                    {{ displayPrecision(latest[key]) }}
                    <DomStatDelta v-if="previous" :change="displayPrecision(latest[key] - previous[key])" />
                </dd>
            </div>
        </dl>
        <p v-else-if="!loading && !error">
            Reputation unknown.
        </p>

        <div v-if="eligible" class="investigation-controls">
            <button type="button" aria-describedby="investigation-cost" :disabled="busy" @click="$emit('investigate')">
                Investigate reputation
            </button>
            <span id="investigation-cost">
                Costs 1 turn.
            </span>
        </div>
        <p v-if="investigating" role="status">
            Investigating reputation…
        </p>
        <p v-else-if="investigationError" role="alert">
            {{ investigationError }}
        </p>
        <p v-else-if="recorded" role="status">
            Reputation updated.
        </p>
    </section>
</template>

<style scoped>
.reputation {
    padding: 0.65rem 0.85rem;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
    overflow-wrap: anywhere;
}

h2 {
    margin: 0;
    font-size: 1rem;
}

dl {
    display: flex;
    flex-wrap: wrap;
    gap: 0.5rem 1rem;
    margin-block: 0.5rem;
}

dt {
    font-size: 0.85rem;
}

dd {
    margin: 0;
    font-weight: 650;
}

.investigation-controls {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0.35rem 0.75rem;
}
</style>
