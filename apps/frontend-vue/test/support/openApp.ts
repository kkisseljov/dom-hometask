import { mount } from '@vue/test-utils';
import { createMemoryHistory } from 'vue-router';
import App from '../../src/app/App.vue';
import { createAppRouter } from '../../src/app/router';

export async function openApp(path: string) {
    const router = createAppRouter(createMemoryHistory());
    await router.push(path);
    const wrapper = mount(App, { global: { plugins: [ router ] } });
    return { router, wrapper };
}