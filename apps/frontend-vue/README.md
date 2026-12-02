# Vue game client

Use Node.js 24 and npm. For interactive use, start PostgreSQL and Spring using the [Spring setup](../backend-spring/README.md). Vite serves the Vue routes and proxies same-origin `/api/v1` requests to Spring at `http://127.0.0.1:8080`.

From the repository root, run the following commands in PowerShell.

```powershell
cd apps/frontend-vue
npm.cmd ci
npm.cmd run dev
```

Open http://localhost:5173 and select **Start new game**. The app navigates to `/games/:sessionId` and reads the saved stats from Spring. Open that URL in a fresh tab or reload it to restore the same game.

Select **Load board** to fetch the notice board, then select **Solve** on an ad. The result updates the saved stats and clears the selection. Saved attempts appear in **Solve history** and remain available after a reload. Select **Load board** again to continue.

Use **Open shop** to reach `/games/:sessionId/shop`. Select **Load shop** to fetch current offers and **Buy**
to submit an offer from that snapshot. A dispatched purchase requires fresh offers and a fresh board.
The shared header restores saved stats, reputation, and purchases on either route. Select
**Investigate reputation** to capture a new measurement.

Open **Automated play** from Home, select a profile, and choose **Start** to launch a run.
Decision and result messages appear as Spring sends them. Scroll up in **Run output** to read
earlier lines, or choose **Jump to latest** to resume following new lines. The final summary
shows why the run stopped, the saved session ID, and the final stats and first target turn when available.
Leaving the page disconnects the stream. If another run is still active when you return, wait
for it to end before trying again.

Use the shared **Home**, **History**, and **Analytics** links to switch pages. History reads saved
manual and automated sessions from Spring in pages of 20, in server order. The table shows
confirmed stats, stored lifecycle, UTC timestamps, and the latest saved reputation in
People, State, and Underworld order, rounded to one decimal place. `? | ? | ?` means
no measurement was saved. Use **Previous** and **Next** to browse, **Refresh** to
reread the displayed page, or **Retry** to repeat a failed read. On narrow screens, focus
the table region and use the arrow keys to scroll horizontally.

Analytics reads saved mission difficulty estimates and outcome counts from Spring
on entry and when you select **Retry** after a read failure.
The table sorts by estimated success rate, highest first, with missing estimates last.
Displayed rates are rounded to the nearest whole percentage point.
Refresh the saved catalog using the [Spring CLI](../backend-spring/README.md).

## Automated checks

Run these commands from `apps/frontend-vue` after installing dependencies.

```powershell
npm.cmd run build
npm.cmd run typecheck
npm.cmd test
```

The tests mount the application with an in-memory router and use MSW fixtures at the Spring HTTP boundary. A fresh application at the saved route simulates reload. Manual browser checks against Spring, live API calls, and NDJSON inspection are a separate developer walkthrough.

For deployment, serve the built `dist` directory with an HTML fallback for Vue routes and forward `/api/v1` to Spring.
