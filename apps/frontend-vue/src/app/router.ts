import { createRouter, type RouterHistory } from 'vue-router';
import GamePage from './pages/game/GamePage.vue';
import HomePage from './pages/home/HomePage.vue';

export function createAppRouter(history: RouterHistory) {
    return createRouter({
        history,
        routes: [
            { path: '/', name: 'home', component: HomePage },
            {
                path: '/games/:sessionId',
                name: 'game',
                component: GamePage,
                props: true,
            },
        ],
    });
}
