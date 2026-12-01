<script lang="ts" setup>
import { onBeforeUnmount, ref } from 'vue';
import { RouterLink, useRouter } from 'vue-router';
import { startGame } from '../../../features/game/gameApi';

const router = useRouter();
const pending = ref(false);
const error = ref('');
let active = true;

onBeforeUnmount(() => {
    active = false;
});

async function start() {
    if (pending.value) {
        return;
    }
    pending.value = true;
    error.value = '';

    try {
        const session = await startGame();
        // Spring can finish the POST after the player has left this page.
        if (!active || router.currentRoute.value.name !== 'home') {
            return;
        }

        await router.push({ name: 'game', params: { sessionId: session.sessionId } });
    } catch (failure) {
        if (active) {
            error.value = failure instanceof Error ? failure.message : 'Could not start a game.';
        }
    } finally {
        if (active) {
            pending.value = false;
        }
    }
}
</script>

<template>
    <h1>Dragons of Mugloar</h1>
    <button :disabled="pending" type="button" @click="start">
        {{ pending ? 'Starting game…' : 'Start new game' }}
    </button>
    <p v-if="error" role="alert">{{ error }}</p>
    <p>
        <RouterLink :to="{ name: 'autoplay' }">
            Automated play
        </RouterLink>
    </p>
</template>
