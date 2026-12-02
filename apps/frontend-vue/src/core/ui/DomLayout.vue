<script setup lang="ts">
withDefaults(defineProps<{ mainMaxWidth?: string }>(), { mainMaxWidth: '64rem' });
</script>

<template>
    <header>
        <nav aria-label="Main navigation">
            <slot name="navigation" />
        </nav>
    </header>
    <main>
        <slot />
    </main>
</template>

<style scoped>
header {
    background: var(--dom-surface);
    border-bottom: 1px solid var(--dom-border);
}

nav,
main {
    max-width: 64rem;
    margin-inline: auto;
    padding: 1rem clamp(1rem, 4vw, 2rem);
}

main {
    max-width: v-bind(mainMaxWidth);
}
</style>
