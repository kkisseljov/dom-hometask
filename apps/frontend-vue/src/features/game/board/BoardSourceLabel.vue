<script setup lang="ts">
import type { BoardSourceMarker } from '../gameTypes';

defineProps<{ marker?: BoardSourceMarker | null }>();

const labels = {
    1: 'Base64 source',
    2: 'ROT13 source',
};
</script>

<template>
    <span v-if="marker" class="source-label" :class="{ 'rot13-source': marker === 2 }">
        {{ labels[marker] }}
    </span>
</template>

<style scoped>
.source-label {
    font-size: 0.8rem;
    font-weight: 600;
    display: inline-block;
    margin-inline-start: 0.25rem;
    padding: 0.1rem 0.4rem;
    color: #174b73;
    border-radius: 0.25rem;
    background: #e2f2ff;
}

.rot13-source {
    color: #623512;
    background: #fce8d1;
}
</style>
