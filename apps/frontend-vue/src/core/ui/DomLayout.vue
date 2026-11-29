<script setup lang="ts">
defineProps<{ wide?: boolean }>();
</script>

<template>
    <header>
        <nav aria-label="Main navigation">
            <slot name="navigation" />
        </nav>
    </header>
    <main :class="{ wide }">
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

main.wide {
    max-width: 88rem;
}
</style>
