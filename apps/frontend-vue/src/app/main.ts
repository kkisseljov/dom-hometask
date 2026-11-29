import { createApp } from 'vue';
import { createWebHistory } from 'vue-router';
import App from './App.vue';
import { createAppRouter } from './router';
import '../core/css/element-defaults.css';

const router = createAppRouter(createWebHistory());
createApp(App).use(router).mount('#app');
