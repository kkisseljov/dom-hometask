<script setup lang="ts">
import { RouterLink, RouterView, useRoute } from 'vue-router';
import DomLayout from '../core/ui/DomLayout.vue';

const route = useRoute();
</script>

<template>
    <DomLayout :wide="route.name === 'game' || route.name === 'shop'">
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
