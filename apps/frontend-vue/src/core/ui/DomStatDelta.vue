<script setup lang="ts">
defineProps<{ change: number }>();
</script>

<template>
    <span v-if="change !== 0" class="delta" :class="{ decrease: change < 0 }">
        {{ change > 0 ? '+' : '−' }}{{ Math.abs(change) }}
    </span>
</template>

<style scoped>
.delta {
    display: inline-block;
    margin-inline-start: 0.25rem;
    font-size: 0.8em;
    white-space: nowrap;
    color: var(--dom-accent);
}

.decrease {
    color: var(--dom-error);
}

@media (prefers-reduced-motion: no-preference) {
    .delta {
        animation: show-delta 240ms ease-out;
    }
}

@keyframes show-delta {
    from {
        transform: translateY(0.2em);
        opacity: 0;
    }
}
</style>
