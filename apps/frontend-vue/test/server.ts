import { setupServer } from 'msw/node';
import { emptyPurchaseHistoryHandler, emptyReputationHistoryHandler } from './support/gameHandlers';

export const server = setupServer(emptyPurchaseHistoryHandler, emptyReputationHistoryHandler);
