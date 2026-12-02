<script setup lang="ts">
import type { SavedSession } from './sessionHistoryTypes';

defineProps<{ rows: SavedSession[] }>();

const missing = 'Not saved';
const reputationNumber = new Intl.NumberFormat('en', {
    minimumFractionDigits: 1,
    maximumFractionDigits: 1,
    useGrouping: false,
});

function formatTime(value: string | null): string {
    return value === null ? missing : value.slice(0, 10) + ' ' + value.slice(11, 19);
}

function formatReputation(reputation: SavedSession['latestReputation']): string {
    if (reputation === null) {
        return '? | ? | ?';
    }

    return [ reputation.people, reputation.state, reputation.underworld ]
        .map((value) => reputationNumber.format(value))
        .join(' | ');
}
</script>

<template>
    <div class="table-region" role="region" aria-labelledby="saved-sessions-title" tabindex="0">
        <table aria-labelledby="saved-sessions-title">
            <caption>
                <span id="saved-sessions-title">
                    Saved sessions
                </span>
                <span id="reputation-order" class="caption-note">
                    Reputation order: People | State | Underworld
                </span>
            </caption>
            <thead>
            <tr>
                <th scope="col">Session ID</th>
                <th scope="col">Play mode</th>
                <th scope="col">Profile version</th>
                <th scope="col">Lives</th>
                <th scope="col">Gold</th>
                <th scope="col">Level</th>
                <th scope="col">Score</th>
                <th scope="col">Turn</th>
                <th scope="col">Status</th>
                <th scope="col">Close reason</th>
                <th scope="col">Closed (UTC)</th>
                <th scope="col">Last response (UTC)</th>
                <th scope="col" aria-describedby="reputation-order">
                    Reputation
                </th>
            </tr>
            </thead>
            <tbody>
            <tr v-for="row in rows" :key="row.sessionId">
                <th scope="row" class="session-id">
                    {{ row.sessionId }}
                </th>
                <td>{{ row.playMode }}</td>
                <td>{{ row.profileVersion ?? missing }}</td>
                <td>{{ row.lives ?? missing }}</td>
                <td>{{ row.gold ?? missing }}</td>
                <td>{{ row.level ?? missing }}</td>
                <td>{{ row.score ?? missing }}</td>
                <td>{{ row.turn ?? missing }}</td>
                <td>{{ row.status }}</td>
                <td>{{ row.closeReason ?? missing }}</td>
                <td>{{ formatTime(row.closedAt) }}</td>
                <td>{{ formatTime(row.lastResponseAt) }}</td>
                <td>{{ formatReputation(row.latestReputation) }}</td>
            </tr>
            </tbody>
        </table>
    </div>
</template>

<style scoped>
.table-region {
    overflow-x: auto;
}

table {
    font-size: 0.8125rem;
    width: 100%;
    border-collapse: collapse;
    background: var(--dom-surface);
}

caption {
    padding-block: 0.5rem;
    font-weight: 600;
    text-align: left;
}

.caption-note {
    font-weight: normal;
    display: block;
}

th,
td {
    padding: 0.375rem 0.25rem;
    border-bottom: 1px solid var(--dom-border);
    text-align: left;
}

.session-id {
    font-family: monospace;
    width: 36ch;
    min-width: 36ch;
    white-space: nowrap;
}

td {
    white-space: nowrap;
}
</style>
