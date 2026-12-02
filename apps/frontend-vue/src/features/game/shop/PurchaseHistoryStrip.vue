<script setup lang="ts">
import { computed } from 'vue';
import type { PurchaseAttempt } from './shopTypes';

const props = defineProps<{ attempts: PurchaseAttempt[] | null; loading: boolean; error: string }>();
defineEmits<{ retry: [] }>();

const summary = computed(() => {
    let successful = 0;
    let rejected = 0;
    let unknown = 0;
    let missingSpend = 0;
    let observedSpend = 0;

    for (const attempt of props.attempts ?? []) {
        if (attempt.shoppingSuccess === null) {
            unknown++;
        } else if (!attempt.shoppingSuccess) {
            rejected++;
        } else {
            successful++;
            const before = attempt.before?.gold;
            const after = attempt.after?.gold;
            if (before == null || after == null) {
                missingSpend++;
            } else {
                observedSpend += before - after;
            }
        }
    }
    return {
        successful,
        rejected,
        unknown,
        missingSpend,
        observedSpend: successful === missingSpend ? null : observedSpend,
    };
});

function outcome(attempt: PurchaseAttempt) {
    if (attempt.shoppingSuccess === null) {
        return 'Unknown outcome';
    }
    return attempt.shoppingSuccess ? 'Successful' : 'Rejected';
}
</script>

<template>
    <section class="purchase-strip" aria-label="Purchase history">
        <div class="purchase-summary">
            <p v-if="loading" role="status">
                Loading purchase history…
            </p>
            <p v-if="error" role="alert">
                {{ error }}
                <button type="button" @click="$emit('retry')">
                    Retry purchase history
                </button>
            </p>

            <p v-if="attempts?.length">
                <strong>Observed gold spent: {{ summary.observedSpend ?? 'Unavailable' }}</strong>
                <span>{{ summary.successful }} successful</span>
                <span>{{ summary.rejected }} rejected</span>
                <span>{{ summary.unknown }} unknown</span>
                <span v-if="summary.missingSpend">
                    Spend unavailable for {{ summary.missingSpend }} successful
                </span>
            </p>
            <p v-else-if="attempts && !loading">
                No saved purchases.
            </p>
        </div>

        <nav aria-label="Shop navigation">
            <slot name="navigation" />
        </nav>

        <details v-if="attempts?.length">
            <summary>Purchase details</summary>
            <ul>
                <li v-for="attempt in attempts" :key="attempt.attemptId">
                    {{ attempt.itemName }} ({{ attempt.cost }} gold) · {{ outcome(attempt) }}
                </li>
            </ul>
        </details>
    </section>
</template>

<style scoped>
.purchase-strip {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    gap: 0.35rem 1rem;
    padding: 0.65rem 0.85rem;
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
}

.purchase-summary {
    flex: 1 1 auto;
    min-width: 0;
}

.purchase-summary p {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    gap: 0.25rem 0.85rem;
    margin: 0;
    overflow-wrap: anywhere;
}

nav {
    margin-inline-start: auto;
}

details {
    flex: 1 0 100%;
    overflow-wrap: anywhere;
}
</style>
