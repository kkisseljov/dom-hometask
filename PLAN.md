# Implementation Plan

The main project session owns this plan, contract decisions, and joint review. The [domain and HTTP contract](DOMAIN.md) define expected behavior. The [repository guidance](AGENTS.md#handoff-and-review) defines how to hand off and review work.

## Stage 1 — Manual game with saved history

| ID | Task | Session / target | Status | Depends on |
| --- | --- | --- | --- | --- |
| S1-01a | Set up PostgreSQL, Liquibase migrations, and the Stage 1 JPA entities. Verify that the changelog applies to an empty test database and can run again without reapplying changesets. | Spring / `apps/backend-spring` | Done | |
| S1-01b | Implement `GameApiClient` and NDJSON capture. Test client orchestration, HTTP behavior with a local stub, archive persistence with temporary files, and one composed flow. | New Spring session / `apps/backend-spring` | Done | S1-01a |
| S1-01c | Implement the JPA repositories and `GameService`. Unit-test the gameplay rules with mocked dependencies. Verify custom repository queries and persistence behavior against test PostgreSQL. | Spring / `apps/backend-spring` | Done | S1-01b |
| S1-01d | Implement `GameController` and integration tests over HTTP with test PostgreSQL and a mocked `GameApiClient`. Simulate start, board, solve, and history, including error responses and persisted state. Keep archive I/O out of these tests. | Java Spring — S1-01d / `apps/backend-spring` | Done | S1-01c |
| S1-02a | Set up the Vue application, shared layout, and routes. Start a game and restore saved session state from its URL. Verify these flows with contract fixtures. | Vue / `apps/frontend-vue` | Done | S1-01d |
| S1-02b | Build the notice board and manual solve flow. Verify explicit board loading, selection, state updates, zero lives, and recovery from the contracted errors. | Vue / `apps/frontend-vue` | Done | S1-02a |
| S1-02c | Display saved solve history and verify the assembled workflow, including reload, with mocked Spring responses. Check the layout on narrow and wide screens and record browser coverage. | Vue / `apps/frontend-vue` | Done | S1-02b |

### Stage 1 verification

- Spring ran 33 tests on disposable PostgreSQL 17.12 before the controller visibility polish. All seven HTTP integration cases passed after that polish. A successful Solve with `success: true` was observed during manual play and has no dedicated HTTP integration case.
- Vue passed the build, type check, and 36 tests with mocked Spring responses. The developer confirmed the manual flow through Spring. The implementer checked the history layout in Chrome and Edge at 360 × 800 and 1440 × 900.
- Vue tests verify encoding an ad ID containing a slash. End-to-end routing of that encoded segment through Spring remains unverified.

## Stage 2 — Manual shop and reputation

| ID | Task | Session / target | Status | Depends on |
| --- | --- | --- | --- | --- |
| S2-01 | Implement shop listing and purchases through Spring. Persist shop offers and purchase attempts, capture upstream exchanges, and verify session updates and error behavior. | Spring / `apps/backend-spring` | Planned | Agreed shop contract |
| S2-02 | Implement explicit reputation investigation through Spring and retain the observation and upstream exchange. | Spring / `apps/backend-spring` | Planned | Agreed reputation contract |
| S2-03 | Add the shop and reputation actions to the game page using the finalized Spring contracts. | Vue / `apps/frontend-vue` | Planned | S2-01, S2-02 |
| S2-04 | Manually verify board, shop listing, and reputation at zero lives and after idle time. Review the NDJSON captures to inform completion and action rules. | Developer / manual QA | Planned | S2-03 |

Agree on the observable behavior and persistence scope before preparing the Spring briefs. Confirm the final Spring contracts before handing off Vue. The automated player and its strategy are the priority after the manual capabilities needed for baseline runs.

## Handoff and status

Use the [review workflow](AGENTS.md#handoff-and-review) and the affected application's conventions. Record the implementation session, verification evidence, and remaining gaps at handoff.

- **Planned** — Listed for future work.
- **Ready** — Dependencies and brief are ready for handoff.
- **In progress** — The implementation session has received the brief.
- **In review** — The implementation and evidence are under review.
- **Polishing** — The implementation session is addressing review findings.
- **Done** — Acceptance criteria are verified and fixes are complete.
- **Blocked** — Record the blocker in the task row or linked note.

## Later stages

These are planned slices. Give their implementation tasks IDs and briefs once their scope is ready.

- Implement offline NDJSON import and verify that importing the same game twice restores history without duplicates.
- Prioritize the automated player and its strategy. Use captured observations to choose a baseline and compare strategies by the share of independent runs reaching 1,000 points.
- Revisit encoded ads in a later slice. Verify the accepted Solve ID format before adding support.
- Build the first analytics view from observed solve attempts.
- Verify both adventures, including responsive and cross-browser play, and prepare the public repository and run instructions.
