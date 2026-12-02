<script setup lang="ts">
defineProps<{ profiles: readonly string[]; disabled: boolean }>();
const profile = defineModel<string>({ required: true });
</script>

<template>
    <div class="profile-field">
        <label for="autoplay-profile">
            Profile
        </label>
        <select id="autoplay-profile" v-model="profile" :disabled="disabled">
            <option disabled value="">
                Select a profile
            </option>
            <option v-for="key in profiles" :key="key" :value="key">
                {{ key }}
            </option>
        </select>
    </div>
</template>

<style scoped>
.profile-field {
    display: grid;
    gap: 0.25rem;
    min-width: 0;
}

select {
    font: inherit;
    max-width: 100%;
    padding: 0.65rem;
    color: var(--dom-text);
    border: 1px solid var(--dom-border);
    border-radius: 0.35rem;
    background: var(--dom-surface);
}
</style>
