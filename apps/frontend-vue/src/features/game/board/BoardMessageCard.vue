<script setup lang="ts">
import { formatWholePercent } from '../../../core/format/formatWholePercent';
import type { BoardMessage } from '../gameTypes';
import BoardSourceLabel from './BoardSourceLabel.vue';

defineProps<{ message: BoardMessage; canSolve: boolean; busy: boolean }>();
const emit = defineEmits<{ solve: [ adId: string ] }>();
</script>

<template>
    <article>
        <h3>
            {{ message.message }}
            <BoardSourceLabel :marker="message.encrypted" />
        </h3>
        <dl>
            <div>
                <dt>Reward</dt>
                <dd>{{ message.reward }}</dd>
            </div>
            <div>
                <dt>Expires in</dt>
                <dd>{{ message.expiresIn }} turns</dd>
            </div>
            <div v-if="message.probability !== null">
                <dt>Difficulty</dt>
                <dd>{{ message.probability }}</dd>
            </div>
            <div>
                <dt>Est. chance</dt>
                <dd>{{ formatWholePercent(message.estimatedProbability) }}</dd>
            </div>
        </dl>

        <button v-if="canSolve" type="button" :disabled="busy" @click="emit('solve', message.adId)">
            Solve
        </button>
    </article>
</template>

<style scoped>
article {
    padding: 0.65rem 0.85rem;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
    overflow-wrap: anywhere;
}

h3 {
    margin: 0;
    font-size: 1rem;
}

dl {
    display: flex;
    flex-wrap: wrap;
    gap: 0.35rem 1rem;
    margin-block: 0.5rem;
}

dl div {
    min-width: 0;
}

dt {
    font-size: 0.85rem;
}

dd {
    margin: 0;
}

button {
    min-height: 2.75rem;
}
</style>
