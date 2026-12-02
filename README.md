# Dragons of Mugloar

A full-stack solution for the Visual and Scripting Adventures. Play manually in Vue or launch an automated game from the browser or CLI. Spring runs both modes through the same gameplay services. PostgreSQL stores session history and the data behind the mission difficulty estimates.

## Run locally

With Docker running, start PostgreSQL, Spring and Vue from the repository root.

```sh
docker compose up --build --wait
```

Open [http://localhost:8081](http://localhost:8081). Spring applies the migrations on startup. If port 8081 is in use, set `MUGLOAR_WEB_PORT` before starting Compose. Playing a game calls the live Mugloar API.

- **Manual play.** Select **Start new game**, load the board, and choose a mission. Visit the shop to buy items or select **Investigate** to measure reputation. Reopen the game URL to view saved stats and history.
- **Automated play.** Open **Automated play** from Home, select a profile such as `estimated-reward-with-healing-v1`, and follow the live log through the final summary.
- **History and Analytics.** Browse saved sessions, including their latest observed reputation, and inspect measured success rates by mission difficulty. A fresh database has bundled estimates available on startup.

To run a profile in the terminal using the same Compose database and archive, run:

```sh
docker compose run --rm backend --autoplay --profile=estimated-reward-with-healing-v1
```

`docker compose down` stops the stack. PostgreSQL data and NDJSON exchanges persist in named volumes.

### Develop with Maven and Vite

Use JDK 25, Docker Compose, and Node.js 24. From the repository root, start the backend in PowerShell.

```powershell
cd apps/backend-spring
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run
```

In a second PowerShell terminal at the repository root, start Vue.

```powershell
cd apps/frontend-vue
npm.cmd ci
npm.cmd run dev
```

On Linux or macOS, use `./mvnw` and `npm` in the same commands.

Open [http://localhost:5173](http://localhost:5173). For IDE and CLI setup, see the [Spring README](apps/backend-spring/README.md).

## Verification

- **Spring.** From `apps/backend-spring`, run `./mvnw clean test` or `.\mvnw.cmd clean test` on Windows. Testcontainers provides disposable PostgreSQL when Docker is running. [Spring verification](apps/backend-spring/README.md#verification-on-disposable-postgresql)
- **Vue.** From `apps/frontend-vue`, run `npm ci`, `npm run build`, `npm run typecheck`, and `npm test`. Vue tests mock Spring. [Vue setup and checks](apps/frontend-vue/README.md)

## How it works

- **Shared gameplay.** Manual HTTP actions and the automated runner use the same services for upstream calls, validation, and persistence. Automated profiles combine rules that propose actions from a shared `DecisionContext`. The runner executes the highest-priority proposal and reevaluates from confirmed state. [Backend class map](apps/backend-spring/README.md#class-map)
- **Exchange archive.** Spring records each upstream request and response or transport failure in one NDJSON file per local session. This preserves the original exchange and its order for debugging and analysis. [Archive format](apps/backend-spring/README.md#game-api-client-and-exchange-archive)
- **Snapshot-based history.** A Solve or Buy links to the exact board ad or shop offer selected. This preserves the advertised reward or price as the game changes and lets analytics attribute an outcome to the right observation. [Database schema](apps/backend-spring/README.md#database-schema)

See the [requirements and API contracts](DOMAIN.md) and [implementation status](PLAN.md).

## Top completed games

The ten highest scores in the local database as of December 2, 2026, among live sessions that reached zero confirmed lives. Both manual and automated play reached the 1,000-point target. Profile reliability across independent runs remains unmeasured.

| Score | Final turn | Mode | Profile |
| ---: | ---: | --- | --- |
| 3,438 | 184 | Automated | `estimated-reward-with-healing-v1` |
| 3,166 | 170 | Automated | `estimated-reward-with-healing-v1` |
| 2,668 | 159 | Automated | `reputation-after-solve-5-turn-min-v1` |
| 2,541 | 153 | Automated | `reputation-after-solve-5-turn-min-v1` |
| 2,528 | 135 | Automated | `estimated-reward-with-healing-v1` |
| 2,469 | 146 | Automated | `reputation-after-solve-5-turn-min-v1` |
| 2,408 | 145 | Automated | `reputation-after-solve-5-turn-min-v1` |
| 2,268 | 137 | Automated | `reputation-after-solve-5-turn-min-v1` |
| 2,254 | 125 | Automated | `random-with-healing-v1` |
| 2,096 | 117 | Automated | `least-sampled-with-healing-v1` |
