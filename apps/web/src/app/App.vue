<script setup>
import { computed, ref } from 'vue'
import { createGameApi } from '../features/game/gameApi.js'

const game = ref(null)
const messages = ref(null)
const shop = ref(null)
const activity = ref([])
const pending = ref('')
const error = ref('')
const outcome = ref('')
const reputation = ref(null)
const gameOver = computed(() => game.value?.lives === 0)
const api = createGameApi((entry) => {
  activity.value.unshift({ ...entry, id: activity.value.length })
})

async function run(label, action) {
  if (pending.value) return
  pending.value = label
  error.value = ''
  try {
    await action()
  } catch (failure) {
    error.value = failure.message
  } finally {
    pending.value = ''
  }
}

function readList(response, key) {
  const list = Array.isArray(response) ? response : response?.[key]
  if (!Array.isArray(list)) {
    throw new Error('Unexpected ' + key + ' response. See API responses.')
  }
  return list
}

async function loadMessages() {
  messages.value = readList(await api.messages(game.value.gameId), 'messages')
}

async function loadShop() {
  shop.value = readList(await api.shop(game.value.gameId), 'items')
}

function invalidateLists() {
  messages.value = null
  shop.value = null
  reputation.value = null
}

function start() {
  return run('Starting game', async () => {
    const started = await api.start()
    if (typeof started?.gameId !== 'string' || !started.gameId) {
      throw new Error('Start response has no game ID. See API responses.')
    }
    game.value = started
    invalidateLists()
    outcome.value = ''
    await loadMessages()
  })
}

function solve(adId) {
  return run('Solving ad', async () => {
    invalidateLists()
    outcome.value = ''
    const result = await api.solve(game.value.gameId, adId)
    const { success, message, ...stats } = result
    game.value = { ...game.value, ...stats }
    outcome.value = message ?? (success ? 'Ad solved.' : 'Ad failed.')
    if (!gameOver.value) await loadMessages()
  })
}

function buy(itemId) {
  return run('Buying item', async () => {
    invalidateLists()
    outcome.value = ''
    const { shoppingSuccess, ...stats } = await api.buy(game.value.gameId, itemId)
    game.value = { ...game.value, ...stats }
    outcome.value = 'Purchase result · ' + String(shoppingSuccess)
    if (!gameOver.value) await loadMessages()
  })
}

function investigate() {
  return run('Investigating reputation', async () => {
    reputation.value = await api.investigate(game.value.gameId)
  })
}
</script>

<template>
  <main>
    <header>
      <h1>Dragons of Mugloar</h1>
      <button :disabled="!!pending" @click="start">Start new game</button>
    </header>

    <p v-if="!game">Start a game to fetch the notice board and inspect its API response.</p>
    <p v-if="pending" role="status">{{ pending }}…</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <p v-if="outcome" role="status">{{ outcome }}</p>

    <template v-if="game">
      <dl class="stats" aria-label="Game stats">
        <div><dt>Score</dt><dd>{{ game.score }}</dd></div>
        <div><dt>Gold</dt><dd>{{ game.gold }}</dd></div>
        <div><dt>Lives</dt><dd>{{ game.lives }}</dd></div>
        <div><dt>Level</dt><dd>{{ game.level }}</dd></div>
        <div><dt>Turn</dt><dd>{{ game.turn }}</dd></div>
      </dl>
      <p v-if="gameOver" role="status">Game over. Final score {{ game.score }}.</p>

      <div v-else class="board">
        <section aria-labelledby="ads-title">
          <div class="section-header">
            <h2 id="ads-title">Notice board</h2>
            <button :disabled="!!pending" @click="run('Loading ads', loadMessages)">Fetch ads</button>
          </div>
          <p v-if="messages?.length === 0">No ads available.</p>
          <ul v-if="messages?.length">
            <li v-for="ad in messages" :key="ad.adId">
              <div>
                <p>{{ ad.message }}</p>
                <small>
                  {{ ad.reward }} gold · Expires in {{ ad.expiresIn }} turns
                  <template v-if="ad.probability != null"> · Difficulty hint: {{ ad.probability }}</template>
                  <template v-if="ad.encrypted != null"> · Encryption marker: {{ ad.encrypted }}</template>
                </small>
              </div>
              <button :disabled="!!pending" :aria-label="'Solve ad ' + ad.adId" @click="solve(ad.adId)">Solve</button>
            </li>
          </ul>
        </section>

        <div class="sidebar">
          <section aria-labelledby="shop-title">
            <div class="section-header">
              <h2 id="shop-title">Shop</h2>
              <button :disabled="!!pending" @click="run('Loading shop', loadShop)">Fetch shop</button>
            </div>
            <p v-if="shop?.length === 0">No items available.</p>
            <ul v-if="shop?.length">
              <li v-for="item in shop" :key="item.id">
                <div><p>{{ item.name }}</p><small>{{ item.cost }} gold</small></div>
                <button :disabled="!!pending" :aria-label="'Buy ' + item.name" @click="buy(item.id)">Buy</button>
              </li>
            </ul>
          </section>
          <section aria-labelledby="reputation-title">
            <div class="section-header">
              <h2 id="reputation-title">Reputation</h2>
              <button :disabled="!!pending" @click="investigate">Investigate</button>
            </div>
            <dl v-if="reputation" class="stats">
              <div><dt>People</dt><dd>{{ reputation.people }}</dd></div>
              <div><dt>State</dt><dd>{{ reputation.state }}</dd></div>
              <div><dt>Underworld</dt><dd>{{ reputation.underworld }}</dd></div>
            </dl>
          </section>
        </div>
      </div>
    </template>

    <section class="responses" aria-labelledby="responses-title">
      <h2 id="responses-title">API responses</h2>
      <p v-if="!activity.length">Requests will appear here.</p>
      <details v-for="entry in activity" :key="entry.id">
        <summary>{{ entry.method }} {{ entry.url }} · {{ entry.status ?? 'Network error' }}</summary>
        <p v-if="entry.error" class="error">{{ entry.error }}</p>
        <pre v-if="entry.body">{{ entry.body }}</pre>
      </details>
    </section>
  </main>
</template>
