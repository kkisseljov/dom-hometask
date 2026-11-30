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
        </template>
        <RouterView />
    </DomLayout>
</template>
