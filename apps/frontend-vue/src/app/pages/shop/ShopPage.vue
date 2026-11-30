<script setup lang="ts">
import { useGameContext } from '../game/gameContext';

defineProps<{ sessionId: string }>();
const { game: { canPlay, pending, shop, loadShop, buy } } = useGameContext();
</script>

<template>
    <section aria-labelledby="shop-heading">
        <div class="shop-toolbar">
            <h2 id="shop-heading">
                Shop
            </h2>
            <RouterLink :to="{ name: 'game', params: { sessionId } }">
                Return to notice board
            </RouterLink>
            <button v-if="canPlay" type="button" :disabled="pending !== null" @click="loadShop">
                Load shop
            </button>
        </div>

        <p v-if="pending === 'shop'" role="status">
            Loading shop offers…
        </p>
        <p v-else-if="!canPlay">
            Shop actions are unavailable.
        </p>
        <p v-else-if="!shop">
            Offers not loaded.
        </p>
        <p v-else-if="shop.items.length === 0">
            No offers in this snapshot.
        </p>
        <ul v-else class="offers">
            <li v-for="item in shop.items" :key="item.id">
                <h3>{{ item.name }}</h3>
                <p>{{ item.cost }} gold</p>
                <p>{{ item.description }}</p>
                <button
                    type="button"
                    :aria-label="'Buy ' + item.name"
                    :disabled="pending !== null"
                    @click="buy(item.id)"
                >
                    Buy
                </button>
            </li>
        </ul>
    </section>
</template>

<style scoped>
.shop-toolbar {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 0.5rem 1rem;
    margin-top: 1.25rem;
}

.shop-toolbar h2 {
    margin: 0;
}

.offers {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 15rem), 1fr));
    gap: 0.75rem;
    padding: 0;
    list-style: none;
}

.offers li {
    padding: 0.85rem;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
    overflow-wrap: anywhere;
}

.offers h3 {
    margin-top: 0;
}
</style>
