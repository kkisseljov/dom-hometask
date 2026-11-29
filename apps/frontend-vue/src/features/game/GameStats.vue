<script setup lang="ts">
import DomStatDelta from '../../core/ui/DomStatDelta.vue';
import type { GameSession } from './gameApi';

defineProps<{ session: GameSession; previousStats: GameSession | null }>();

const fields = [
    { key: 'lives', label: 'Lives' },
    { key: 'gold', label: 'Gold' },
    { key: 'level', label: 'Level' },
    { key: 'score', label: 'Score' },
    { key: 'highScore', label: 'High score' },
    { key: 'turn', label: 'Turn' },
] as const;
</script>

<template>
    <dl aria-label="Saved game stats">
        <div>
            <dt>Status</dt>
            <dd>{{ session.status }}</dd>
        </div>
        <div v-if="session.closeReason">
            <dt>Close reason</dt>
            <dd>{{ session.closeReason }}</dd>
        </div>
        <div v-for="{ key, label } in fields" :key="key">
            <dt>{{ label }}</dt>
            <dd>
                {{ session[key] }}
                <DomStatDelta v-if="previousStats" :change="session[key] - previousStats[key]" />
            </dd>
        </div>
    </dl>
</template>

<style scoped>
dl {
    display: flex;
    flex-wrap: wrap;
    gap: 0.5rem 1.5rem;
    padding: 0.65rem 0.85rem;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
}

dl div {
    min-width: 0;
    overflow-wrap: anywhere;
}

dt {
    font-size: 0.85rem;
}

dd {
    margin: 0.1rem 0 0;
    font-weight: 650;
}

@media (min-width: 52rem) {
    dl {
        display: grid;
        grid-auto-flow: column;
        grid-auto-columns: minmax(0, max-content);
        justify-content: start;
    }
}
</style>
