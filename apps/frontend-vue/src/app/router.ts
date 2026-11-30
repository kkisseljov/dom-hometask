import { createRouter, type RouterHistory } from 'vue-router';
import GameLayout from './pages/game/GameLayout.vue';
import GamePage from './pages/game/GamePage.vue';
import HomePage from './pages/home/HomePage.vue';
import ShopPage from './pages/shop/ShopPage.vue';

export function createAppRouter(history: RouterHistory) {
    const routes = [
        { path: '/', name: 'home', component: HomePage },
        {
            path: '/games/:sessionId',
            component: GameLayout,
            props: true,
            children: [
                {
                    path: '',
                    name: 'game',
                    component: GamePage,
                    props: true,
                },
                {
                    path: 'shop',
                    name: 'shop',
                    component: ShopPage,
                    props: true,
                },
            ],
        },
    ];
    return createRouter({ history, routes });
}
