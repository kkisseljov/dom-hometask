<script setup lang="ts">
import { computed, provide } from 'vue';
import { useRoute } from 'vue-router';
import { readSolveHistory } from '../../../features/game/gameApi';
import GameStats from '../../../features/game/GameStats.vue';
import { useSavedHistory } from '../../../features/game/history/useSavedHistory';
import ReputationPanel from '../../../features/game/reputation/ReputationPanel.vue';
import { readReputationHistory } from '../../../features/game/reputation/reputationApi';
import PurchaseHistoryStrip from '../../../features/game/shop/PurchaseHistoryStrip.vue';
import { readPurchaseHistory } from '../../../features/game/shop/shopApi';
import { useGameSession } from '../../../features/game/useGameSession';
import { gameContextKey } from './gameContext';

const props = defineProps<{ sessionId: string }>();
const getSessionId = () => props.sessionId;
const route = useRoute();
const boardIsVisible = () => route.name === 'game' && route.params.sessionId === props.sessionId;
const solves = useSavedHistory(getSessionId, readSolveHistory, boardIsVisible);
const purchases = useSavedHistory(getSessionId, readPurchaseHistory);
const reputation = useSavedHistory(getSessionId, readReputationHistory);
const game = useGameSession(getSessionId, solves.refresh, purchases.refresh);
provide(gameContextKey, { game, solves });

const { attempts: purchaseAttempts, loading: purchaseLoading, error: purchaseError } = purchases;
const { loading: reputationLoading, error: reputationError } = reputation;
const {
    session,
    previousStats,
    loading,
    pending,
    canSolve,
    investigations,
    investigationError,
    investigate,
    purchaseFeedback,
    shopError,
} = game;

const observations = computed(() => {
    // A delayed history read can contribute earlier observations, but cannot remove a committed POST.
    const saved = reputation.attempts.value ?? [];
    const byId = new Map(saved.map((observation) => [ observation.observationId, observation ]));
    for (const observation of investigations.value) {
        byId.set(observation.observationId, observation);
    }
    return [ ...byId.values() ].sort((first, second) => first.exchangeOrder - second.exchangeOrder);
});
</script>

<template>
    <h1>Game session</h1>

    <p v-if="loading" role="status">
        Loading saved game…
    </p>
    <p v-else-if="!session" role="alert">
        {{ game.error.value }}
    </p>

    <div class="game-header">
        <GameStats v-if="session" :session="session" :previous-stats="previousStats" />
        <ReputationPanel
            :observations="observations"
            :loading="reputationLoading"
            :error="reputationError"
            :eligible="session !== null"
            :busy="pending !== null"
            :investigating="pending === 'investigate'"
            :recorded="investigations.length > 0"
            :investigation-error="investigationError"
            @retry="reputation.refresh"
            @investigate="investigate"
        />
    </div>

    <PurchaseHistoryStrip
        :attempts="purchaseAttempts"
        :loading="purchaseLoading"
        :error="purchaseError"
        @retry="purchases.refresh"
    >
        <template #navigation>
            <RouterLink :to="{ name: 'shop', params: { sessionId } }">
                Open shop
            </RouterLink>
        </template>
    </PurchaseHistoryStrip>

    <p v-if="pending === 'buy'" role="status">
        Buying item…
    </p>
    <p v-if="purchaseFeedback" role="status">
        {{ purchaseFeedback }}
    </p>
    <p v-if="shopError" role="alert">
        {{ shopError }}
    </p>

    <RouterLink v-if="session && !canSolve" :to="{ name: 'home' }">
        Start a new game
    </RouterLink>

    <RouterView />
</template>

<style scoped>
.game-header {
    display: grid;
    gap: 0.75rem;
    margin-block: 0.75rem;
}

.game-header > * {
    margin: 0;
    min-width: 0;
}

@media (min-width: 58rem) {
    .game-header {
        grid-template-columns: minmax(0, 3fr) minmax(0, 2fr);
        align-items: stretch;
    }
}
</style>
