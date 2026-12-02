# Dragons of Mugloar

A Vue game client backed by Spring and PostgreSQL. Start a game, fetch the notice board, solve an ad, and review saved attempts. Spring records exchanges with the upstream game API in NDJSON.

The assignment covers manual play and automated play, both with a target of at least 1,000 points. The first manual slice is complete. Shop, reputation, and automated play are tracked in [PLAN.md](PLAN.md). See [DOMAIN.md](DOMAIN.md) for requirements and the HTTP contract.

## Run locally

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

Open [http://localhost:5173](http://localhost:5173). Use **Start new game**, **Load board**, then **Solve**. Reload the game URL to restore the saved stats and history. Starting a game, loading a board, or solving an ad through the running application can call the live game API.

## Verification

- [Spring setup and PostgreSQL tests](apps/backend-spring/README.md) explains IDE launch, disposable databases, and the exchange archive.
- [Vue setup and tests](apps/frontend-vue/README.md) lists build, type check, and test commands. Automated Vue tests mock Spring, while manual checks use the running backend.

## Top completed games

These are the ten highest scores recorded in the local database as of December 2, 2026, among sessions with zero confirmed lives. The table shows selected results from live games.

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
