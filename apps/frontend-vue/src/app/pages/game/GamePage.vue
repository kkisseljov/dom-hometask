<script setup lang="ts">
import NoticeBoard from '../../../features/game/board/NoticeBoard.vue';
import SolveHistory from '../../../features/game/history/SolveHistory.vue';
import { useGameContext } from './gameContext';

defineProps<{ sessionId: string }>();
const { game, solves } = useGameContext();
const { attempts, loading: historyLoading, error: historyError, refresh: refreshHistory } = solves;
const { session, error, board, result, pending, canPlay, canSolve, loadBoard, solve } = game;
</script>

<template>
    <p v-if="session && error" role="alert">
        {{ error }}
    </p>

    <p v-if="result" class="solve-result" :class="{ 'solve-success': result.success }" role="status">
        {{ result.success ? 'Solve succeeded.' : 'Solve failed.' }} {{ result.message }}
    </p>
    <p v-if="pending === 'solve'" role="status">
        Solving ad…
    </p>

    <section v-if="canPlay" aria-labelledby="notice-board-heading">
        <div class="board-toolbar">
            <h2 id="notice-board-heading">
                Notice board
            </h2>
            <button type="button" :disabled="pending !== null" @click="loadBoard">
                Load board
            </button>
        </div>

        <p v-if="pending === 'board'" role="status">
            Loading board…
        </p>
        <div v-show="pending !== 'board'">
            <NoticeBoard
                :key="sessionId"
                :snapshot="board"
                :can-solve="canSolve"
                :busy="pending !== null"
                @solve="solve"
            />
        </div>
    </section>

    <SolveHistory
        :attempts="attempts"
        :loading="historyLoading"
        :error="historyError"
        @retry="refreshHistory"
    />
</template>

<style scoped>
.solve-result {
    padding: 0.5rem 0.75rem;
    border-inline-start: 0.2rem solid currentColor;
    color: var(--dom-error);
    background: #f8e6e2;
}

.solve-success {
    color: var(--dom-accent);
    background: #e4efe6;
}

.board-toolbar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0.5rem 1rem;
    margin-top: 1.25rem;
}

.board-toolbar h2 {
    margin: 0;
}
</style>
