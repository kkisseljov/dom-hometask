<script setup lang="ts">
import { computed } from 'vue';

const props = defineProps<{
    page: number;
    totalPages: number;
    disabled: boolean;
    label: string;
}>();
const emit = defineEmits<{ 'request-page': [ page: number ] }>();

const previous = computed(() => {
    if (!props.disabled && props.page > 0 && props.totalPages > 0) {
        return Math.min(props.page - 1, props.totalPages - 1);
    }
});
const next = computed(() => {
    if (!props.disabled && props.page + 1 < props.totalPages) {
        return props.page + 1;
    }
});

function requestPage(page: number | undefined) {
    if (page !== undefined) {
        emit('request-page', page);
    }
}
</script>

<template>
    <nav :aria-label="label">
        <button :disabled="previous === undefined" type="button" @click="requestPage(previous)">
            Previous
        </button>
        <button :disabled="next === undefined" type="button" @click="requestPage(next)">
            Next
        </button>
    </nav>
</template>

<style scoped>
nav {
    display: flex;
    gap: 0.75rem;
}
</style>
