<script setup lang="ts">
import { computed } from 'vue';
import { RouterLink, RouterView, useRoute } from 'vue-router';
import DomLayout from '../core/ui/DomLayout.vue';

const route = useRoute();
const mainMaxWidth = computed(() => {
    switch (route.name) {
        case 'history':
            return '80rem';
        case 'game':
        case 'shop':
            return '88rem';
        default:
            return undefined;
    }
});
</script>

<template>
    <DomLayout :main-max-width="mainMaxWidth">
        <template #navigation>
            <RouterLink :to="{ name: 'home' }">
                Home
            </RouterLink>
            <RouterLink :to="{ name: 'history' }">
                History
            </RouterLink>
            <RouterLink :to="{ name: 'analytics' }">
                Analytics
            </RouterLink>
        </template>
        <RouterView />
    </DomLayout>
</template>

<style scoped>
a + a {
    margin-inline-start: 1rem;
}

a[aria-current='page'] {
    font-weight: 700;
}
</style>
