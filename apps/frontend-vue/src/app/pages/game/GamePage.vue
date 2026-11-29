<script setup lang="ts">
import NoticeBoard from '../../../features/game/board/NoticeBoard.vue';
import GameStats from '../../../features/game/GameStats.vue';
import SolveHistory from '../../../features/game/history/SolveHistory.vue';
import { useSolveHistory } from '../../../features/game/history/useSolveHistory';
import { useGameSession } from '../../../features/game/useGameSession';

const props = defineProps<{ sessionId: string }>();
const {
    attempts,
    loading: historyLoading,
    error: historyError,
    refresh: refreshHistory,
} = useSolveHistory(() => props.sessionId);

const {
    session,
    previousStats,
    loading,
    error,
    board,
    result,
    pending,
    canLoadBoard,
    canSolve,
    loadBoard,
    solve,
} = useGameSession(() => props.sessionId, () => void refreshHistory());
</script>

<template>
    <h1>Game session</h1>

    <p v-if="loading" role="status">
        Loading saved game…
    </p>
    <GameStats v-if="session" :session="session" :previous-stats="previousStats" />
    <p v-if="error" role="alert">
        {{ error }}
    </p>

    <p v-if="result" class="solve-result" :class="{ 'solve-success': result.success }" role="status">
        {{ result.success ? 'Solve succeeded.' : 'Solve failed.' }} {{ result.message }}
    </p>
    <p v-if="pending === 'solve'" role="status">
        Solving ad…
    </p>

    <RouterLink v-if="session && !canSolve" :to="{ name: 'home' }">
        Start a new game
    </RouterLink>

    <section v-if="canLoadBoard" aria-labelledby="notice-board-heading">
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
            <NoticeBoard :key="sessionId" :snapshot="board" :can-solve="canSolve" @solve="solve" />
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
