# Implementation Plan

The main project session owns this plan, contract decisions, and joint review. The [domain and HTTP contract](DOMAIN.md) define expected behavior. The [repository guidance](AGENTS.md#handoff-and-review) defines how to hand off and review work.

## Stage 1 — Manual game with saved history

| ID | Task | Session / target | Status | Depends on |
| --- | --- | --- | --- | --- |
| S1-01a | Set up PostgreSQL, Liquibase migrations, and the Stage 1 JPA entities. Verify that the changelog applies to an empty test database and can run again without reapplying changesets. | Spring / `apps/backend-spring` | Done | |
| S1-01b | Implement `GameApiClient` and NDJSON capture. Test client orchestration, HTTP behavior with a local stub, archive persistence with temporary files, and one composed flow. | New Spring session / `apps/backend-spring` | Done | S1-01a |
| S1-01c | Implement the JPA repositories and `GameService`. Unit-test the gameplay rules with mocked dependencies. Verify custom repository queries and persistence behavior against test PostgreSQL. | Spring / `apps/backend-spring` | In review | S1-01b |
| S1-01d | Implement `GameController` and integration tests over HTTP with test PostgreSQL and a mocked `GameApiClient`. Simulate start, board, solve, and history, including error responses and persisted state. Keep archive I/O out of these tests. | Spring / `apps/backend-spring` | Planned | S1-01c |
| S1-02 | Build the Vue layout, game page, session restoration, and history against the [HTTP contract](DOMAIN.md#stage-1-http-contract-draft). Test with contract fixtures and verify the assembled flow after the backend is available. | Vue / `apps/frontend-vue` | Planned | Agreed contract for implementation. S1-01d for integrated verification. |

### Handoff and status

- **Planned** — The task is listed for future work.
- **Ready** — Dependencies are resolved and the brief is ready to hand off.
- **In progress** — The implementation session has received the brief.
- **In review** — The main session is reviewing the implementation and its verification evidence.
- **Polishing** — The implementation session is addressing agreed review findings.
- **Done** — The acceptance criteria have been checked and agreed fixes are complete.
- **Blocked** — Record the blocker in the task row or in a linked note.

Prepare each implementation brief in the main session when its preceding work has been reviewed. When a task is handed off, record its session and link its brief if it lives separately. The brief names the expected behavior, acceptance checks, target application, and decisions reserved for the main session. Record the actual checks and remaining gaps at review. Keep agreed fixes with the original implementation session when available.

## Later stages

These are planned slices. Give their implementation tasks IDs and briefs once their scope is ready.

- Add shop and reputation to the shared gameplay service and history.
- Implement offline NDJSON import and verify that importing the same game twice restores history without duplicates.
- Add the automated player and measure the share of runs reaching 1,000 points.
- Build the first analytics view from observed solve attempts.
- Verify both adventures, including responsive and cross-browser play, and prepare the public repository and run instructions.
