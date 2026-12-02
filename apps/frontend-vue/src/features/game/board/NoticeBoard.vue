<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { formatWholePercent } from '../../../core/format/formatWholePercent';
import type { BoardSnapshot } from '../gameTypes';
import BoardMessageCard from './BoardMessageCard.vue';
import BoardSourceLabel from './BoardSourceLabel.vue';

const props = defineProps<{ snapshot: BoardSnapshot | null; canSolve: boolean; busy: boolean }>();
const emit = defineEmits<{ solve: [ adId: string ] }>();

const sortOptions = [
    { field: 'expiresIn', label: 'Expiration' },
    { field: 'reward', label: 'Reward' },
] as const;

type SortField = typeof sortOptions[number]['field'];
const sortField = ref<SortField>('expiresIn');
const descending = ref(true);

const messages = computed(() => {
    const field = sortField.value;
    const direction = descending.value ? -1 : 1;
    return props.snapshot?.messages.slice().sort((left, right) => direction * (left[field] - right[field])) ?? [];
});

function changeSort(field: SortField) {
    descending.value = sortField.value !== field || !descending.value;
    sortField.value = field;
}

const phoneViewport = window.matchMedia?.('(max-width: 40rem)');
const showCards = ref(phoneViewport?.matches ?? false);

function updatePresentation(event: MediaQueryListEvent) {
    showCards.value = event.matches;
}

onMounted(() => phoneViewport?.addEventListener('change', updatePresentation));
onUnmounted(() => phoneViewport?.removeEventListener('change', updatePresentation));

function selectAd(adId: string) {
    emit('solve', adId);
}
</script>

<template>
    <div v-if="messages.length" class="board-sort" role="group" aria-label="Sort ads">
        <button
            v-for="{ field, label } in sortOptions"
            :key="field"
            type="button"
            :aria-pressed="sortField === field"
            @click="changeSort(field)"
        >
            {{ label }}
            <span v-if="sortField === field">
                ({{ descending ? 'descending' : 'ascending' }})
            </span>
        </button>
    </div>

    <p v-if="snapshot === null">
        Board not loaded.
    </p>
    <p v-else-if="snapshot.messages.length === 0">
        No ads on this board.
    </p>

    <ul v-else-if="showCards">
        <li v-for="message in messages" :key="message.adId">
            <BoardMessageCard :message="message" :can-solve="canSolve" :busy="busy" @solve="selectAd" />
        </li>
    </ul>

    <table v-else aria-label="Notice board ads">
        <thead>
        <tr>
            <th scope="col">
                Message
            </th>
            <th scope="col" class="compact">
                Reward
            </th>
            <th scope="col" class="compact">
                Expires in
            </th>
            <th scope="col">
                Difficulty
            </th>
            <th scope="col" class="compact">
                Est. chance
            </th>
            <th v-if="canSolve" scope="col" class="compact">
                Action
            </th>
        </tr>
        </thead>
        <tbody>
        <tr v-for="message in messages" :key="message.adId">
            <td class="message">
                {{ message.message }}
                <BoardSourceLabel :marker="message.encrypted" />
            </td>
            <td class="compact">
                {{ message.reward }}
            </td>
            <td class="compact">
                {{ message.expiresIn }} turns
            </td>
            <td>
                <span class="difficulty">
                    {{ message.probability ?? '—' }}
                </span>
            </td>
            <td class="compact">
                {{ formatWholePercent(message.estimatedProbability) }}
            </td>
            <td v-if="canSolve" class="compact">
                <button type="button" :disabled="busy" @click="selectAd(message.adId)">
                    Solve
                </button>
            </td>
        </tr>
        </tbody>
    </table>
</template>

<style scoped>
.board-sort {
    display: flex;
    flex-wrap: wrap;
    gap: 0.4rem;
    margin-top: 0.75rem;
}

.board-sort button {
    padding: 0.35rem 0.65rem;
}

.board-sort button[aria-pressed="false"] {
    color: var(--dom-accent);
    background: var(--dom-surface);
}

ul {
    display: grid;
    gap: 0.5rem;
    padding: 0;
    list-style: none;
}

table {
    width: 100%;
    margin-block: 0.75rem;
    border-collapse: collapse;
    background: var(--dom-surface);
}

th,
td {
    padding: 0.35rem 0.65rem;
    text-align: start;
    border-bottom: 1px solid var(--dom-border);
}

.message {
    width: 100%;
    overflow-wrap: anywhere;
}

.compact {
    white-space: nowrap;
}

.difficulty {
    display: block;
    width: max-content;
    max-width: 11rem;
    overflow-wrap: anywhere;
}

td button {
    padding: 0.35rem 0.75rem;
}
</style>
