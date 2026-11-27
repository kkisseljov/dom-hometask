# Dragons of Mugloar

A local Vue interface for playing the game manually and inspecting the assignment API.

## Assignment scope

The [fullstack task overview](reference-materials/test-task-overview.md) requires both adventures, responsive and cross-browser UI, state management, error handling, input validation, and unit tests.

- [Visual Adventure](reference-materials/visual-adventure-frontend.md) asks for a browser game in which a player can reach 1,000 points.
- [Scripting Adventure](reference-materials/scripting-adventure-backend.md) asks for a program that plays automatically and reliably reaches 1,000 points.
- This slice covers the manual exploration workflow. See [DOMAIN.md](DOMAIN.md) for the acceptance criteria and open questions.

The current explorer is in `apps/web`. The Stage 1 persistence module is in [apps/backend-spring](apps/backend-spring/README.md). The planned Vue application is `apps/frontend-vue`.

Submit by 2 December 2026. Share a link to a public GitHub or GitLab repository with a README explaining how to run the project.

## Run locally

Use Node.js 24 and npm. From the repository root:

```powershell
cd apps/web
npm ci
npm run dev
```

Open [http://localhost:5173](http://localhost:5173). The Vite dev server forwards same-origin `/api/v2/` requests to the game API. The app page opens without contacting the game API. Game state and the request log live in the current tab until it reloads.

## Inspect a game

1. Click **Start new game** to create a game and fetch the notice board.
2. Open the `GET /api/v2/{gameId}/messages` entry under **API responses** to see the raw response and HTTP status.
3. Choose **Solve** on an ad or **Fetch shop** and **Buy** on an item. The game stats update from the action response and the notice board refreshes while lives remain.
4. Use **Investigate** to inspect reputation. Failed requests also appear in the log.

## Verification

Run `npm run build` from `apps/web` to compile the app. Use the development server for the live walkthrough. A hosted build would need a server to forward `/api/v2/` requests. The 1,000-point acceptance criterion remains to be tested.

The page and game controls are in [App.vue](apps/web/src/app/App.vue), the endpoint mappings are in [gameApi.js](apps/web/src/features/game/gameApi.js), and the proxy is in [vite.config.js](apps/web/vite.config.js).
