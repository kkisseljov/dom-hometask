import { http, HttpResponse } from 'msw';

export const emptyHistoryHandler = http.get('http://localhost:5173/api/v1/games/:sessionId/history', ({ params }) => {
    return HttpResponse.json({ sessionId: params.sessionId, attempts: [] });
});