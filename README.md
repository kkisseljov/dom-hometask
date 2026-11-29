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
