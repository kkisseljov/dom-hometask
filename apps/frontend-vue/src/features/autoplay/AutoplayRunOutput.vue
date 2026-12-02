<script setup lang="ts">
import { onBeforeUpdate, onMounted, onUpdated, useTemplateRef } from 'vue';

const props = defineProps<{ messages: readonly string[] }>();
const viewport = useTemplateRef('viewport');
let wasAtBottom = true;

function jumpToLatest() {
    const output = viewport.value;
    if (output) {
        output.scrollTop = output.scrollHeight;
    }
}

onMounted(jumpToLatest);

onBeforeUpdate(() => {
    const output = viewport.value;
    if (output) {
        // Measure the prior layout before new lines increase the scroll height.
        wasAtBottom = output.scrollHeight - output.clientHeight - output.scrollTop <= 1;
    }
});

onUpdated(() => {
    const output = viewport.value;
    if (!output) {
        return;
    }
    if (props.messages.length === 0) {
        output.scrollTop = 0;
        output.scrollLeft = 0;
    } else if (wasAtBottom) {
        jumpToLatest();
    }
});
</script>

<template>
    <section aria-labelledby="autoplay-output-heading">
        <div class="output-heading">
            <h2 id="autoplay-output-heading">
                Run output
            </h2>
            <button type="button" @click="jumpToLatest">
                Jump to latest
            </button>
        </div>
        <pre
            ref="viewport"
            class="run-output"
            tabindex="0"
            aria-labelledby="autoplay-output-heading"
            v-text="messages.join('\n')"
        ></pre>
    </section>
</template>

<style scoped>
.output-heading {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    justify-content: space-between;
    gap: 0.5rem;
    margin-top: 1rem;
}

.output-heading h2 {
    margin: 0;
}

.run-output {
    overflow: auto;
    box-sizing: border-box;
    max-width: 100%;
    height: 18rem;
    margin: 0.5rem 0 0;
    padding: 0.75rem;
    overflow-anchor: none;
    white-space: pre;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
}
</style>
