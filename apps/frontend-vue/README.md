# Vue game client

## Local development

Use Node.js 24 and start PostgreSQL and Spring using the [Spring setup](../backend-spring/README.md#run-locally). Run these commands from the repository root in PowerShell.

```powershell
cd apps/frontend-vue
npm.cmd ci
npm.cmd run dev
```

Open [http://localhost:5173](http://localhost:5173). Vite proxies same-origin `/api/v1` requests to Spring at `http://127.0.0.1:8080`.

## What to try

- **Manual play.** Select **Start new game**, **Load board**, then **Solve**. Use **Open shop** and **Load shop** to buy an item. After a dispatched purchase, load fresh offers or a fresh board before the next selection. Select **Investigate reputation** to take a measurement. Reopen the game URL to restore saved stats and history.
- **Automated play.** Open **Automated play** from Home, select a profile, and choose **Start**. Follow the run output and final summary. **Jump to latest** resumes following new lines. Leaving the page disconnects the stream.
- **History.** Browse saved sessions with **Previous** and **Next**. **Refresh** rereads the displayed page. On narrow screens, focus the table region and use the arrow keys to scroll.
- **Analytics.** View saved mission difficulty estimates and outcome counts. Refresh the estimates with the [Spring CLI](../backend-spring/README.md#mission-difficulty-catalog).

## Project structure

I adapted a structure that has worked well for me in projects using other stacks.
The main boundary is between the screens the application puts together and the
product capabilities those screens use.

- **`src/app`** owns routes, navigation, and screen-level coordination. A page
  decides what to load, which actions to offer, and how to handle loading or failure.
  For example, `HistoryPage` coordinates page reads, Refresh, and Retry.
- **`src/features`** owns product capabilities such as manual gameplay, automated
  play, and saved session history. A feature groups its components, types, API calls,
  and capability-specific state as needed. For example, session history defines
  how to read saved sessions and how to render them in `SavedSessionTable`.
- **`src/core`** is the shared, product-independent layer. It holds UI primitives
  and infrastructure such as `DomLayout`, `DomPager`, and reusable validators.
  `DomPager` calculates page targets and emits the chosen page. `HistoryPage`
  decides when to fetch it.

The app can use features and core. Features can use core. This gives each screen
a clear entry point and keeps related product behavior together. See the
[Vue conventions](AGENTS.md#source-organization-and-naming) for placement and naming rules.

## Verification

Run from `apps/frontend-vue` after installing dependencies.

```powershell
npm.cmd run build
npm.cmd run typecheck
npm.cmd test
```

The suites in `test/integration/` mount the Vue application with its router and use MSW to mock Spring HTTP responses. Shared fixtures and helpers live under `test/`.

## Deployment

Serve `dist` with an HTML fallback for Vue routes and forward `/api/v1` to Spring.
