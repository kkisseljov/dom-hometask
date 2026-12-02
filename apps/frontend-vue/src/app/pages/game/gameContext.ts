import { inject, type InjectionKey } from 'vue';
import type { SolveAttempt } from '../../../features/game/gameTypes';
import type { useSavedHistory } from '../../../features/game/history/useSavedHistory';
import type { useGameSession } from '../../../features/game/useGameSession';

interface GameContext {
    game: ReturnType<typeof useGameSession>;
    solves: ReturnType<typeof useSavedHistory<SolveAttempt>>;
}

export const gameContextKey: InjectionKey<GameContext> = Symbol('game context');

export function useGameContext() {
    const context = inject(gameContextKey);
    if (!context) {
        throw new Error('Game pages require the game layout.');
    }
    return context;
}
