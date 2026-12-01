import { createRouter, type RouterHistory } from 'vue-router';
import AnalyticsPage from './pages/analytics/AnalyticsPage.vue';
import AutoplayPage from './pages/autoplay/AutoplayPage.vue';
import GameLayout from './pages/game/GameLayout.vue';
import GamePage from './pages/game/GamePage.vue';
import HistoryPage from './pages/history/HistoryPage.vue';
import HomePage from './pages/home/HomePage.vue';
import ShopPage from './pages/shop/ShopPage.vue';

export function createAppRouter(history: RouterHistory) {
    const routes = [
        { path: '/', name: 'home', component: HomePage },
        { path: '/history', name: 'history', component: HistoryPage },
        { path: '/analytics', name: 'analytics', component: AnalyticsPage },
        { path: '/autoplay', name: 'autoplay', component: AutoplayPage },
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
