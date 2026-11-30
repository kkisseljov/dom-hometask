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
| S2-01 | Implement shop listing, purchases, and a separate purchase history read through Spring. Persist the item catalog, offers, and attempts, capture upstream exchanges, and verify session updates and error behavior. | Spring / `apps/backend-spring` | Done | [Agreed shop contract](DOMAIN.md#stage-2-http-contract-for-review). Accepted after Spring review and 38 passing tests with disposable PostgreSQL. Live Shop and Buy remain for manual verification. |
| S2-02 | Implement explicit reputation investigation and saved history through Spring. Retain each successful observation and its upstream exchange. | Spring / `apps/backend-spring` | Done | [Agreed reputation contract](DOMAIN.md#reputation-contract). Accepted after Spring and main-session review. See verification below. |
| S2-03 | Add the shop route, shared game stats and reputation header, and purchase history strip using the finalized Spring contracts. | Vue / `apps/frontend-vue` | Done | S2-01, S2-02. Accepted after Vue and main-session review. See verification below. |
| S2-04 | Manually verify board, shop listing, and reputation at zero lives and after idle time. Check purchase behavior separately on disposable games and review the NDJSON captures to inform completion and action rules. | Developer / manual QA | Done | S2-03. See manual QA evidence below. |
| S2-05 | Reorganize the Spring backend by gameplay capability and preserve the accepted behavior. | Spring / `apps/backend-spring` | Done | Baseline `ab09611`. Accepted after Spring and main-session review. See verification below. |
| S2-06 | Reorganize Spring gameplay tests by capability and extract focused fixtures and shared test setup. | Spring / `apps/backend-spring` | Done | Baseline `60f3548`. Accepted implementation `97f9c2c`. See verification below. |

### S2-02 verification

S2-02 used separate preparation and implementation phases. Spring and the main session reviewed the implemented contract and test assertions. The saved Maven run reported 45 passing tests with zero failures or skips on disposable PostgreSQL 17.12, including 18 HTTP cases. Liquibase applied nine changesets on startup and zero on restart.

The HTTP tests check exact decimal round-tripping, committed state, repeated samples, session isolation, dispatch ordering, upstream failures, and action conflicts before dispatch. The capture tests check raw NDJSON bodies and shared exchange ordering. The suite did not inject a database commit failure after archive capture. Live upstream checks remain in S2-04.

### S2-05 scope and checkpoints

The reorganization was reviewed against baseline commit `ab09611` (`stage 2 - before refactor`). The [Spring README](apps/backend-spring/README.md) documents the resulting workflow entry points and route ownership.

1. Move the upstream client to `integration.mugloar` as `MugloarClient` and move canonical UUID parsing to `infrastructure.http.binding.CanonicalUuidParser`. Verify request binding and exchange capture.
2. Move entities, repositories and workflow services into the session, board, solve, shop and reputation packages. Keep one owner for shared action locking and keep transaction ownership visible at the service entry points.
3. Keep the six gameplay operations and both explicit HEAD handlers in `GameController`. Move saved session, Solve history, purchase history and reputation history reads into their capability controllers. Centralize HTTP error mapping and verify existing routes, JSON, status codes and headers. Add the board snapshots controller when a saved-board route has an agreed contract.
4. Review test organization with the main session. Keep shared HTTP and PostgreSQL setup and preserve cross-capability contention scenarios. Run the full suite on disposable PostgreSQL, including the Liquibase restart test.

Acceptance requires preserving the HTTP contracts, NDJSON format and dispatch ordering, PostgreSQL behavior, and existing Liquibase changeset contents and identities.

Final polishing separated `game.purchase` from `game.shop`. Shop owns the catalog, snapshots, and offers. Purchase owns Buy orchestration, attempt persistence, and saved purchase history. Purchase depends on the selected shop offer, with no reverse dependency. Buy POST remains in `GameController` and the purchase history controller lives with its workflow.

### S2-05 verification

The main session checked the routes and error boundaries against `DOMAIN.md` and reviewed the HTTP test assertions. They cover successful and rejected purchases, rejection before upstream dispatch, committed attempts with an unknown outcome after dispatch, historical offer prices, snapshot invalidation, preserved session stats, and contention across Buy, Solve, and investigation.

The final `mvnw.cmd clean test` on disposable PostgreSQL 17.12 passed 45 tests, including 18 HTTP cases, with zero failures or skips. The main session checked the saved Surefire reports and ran `git diff --check ab09611`. The baseline diff showed no migration resource changes. Liquibase applied nine changesets on startup and zero on restart. The developer reported a successful Spring and Vue walkthrough after the Purchase split.

The running connector's handling of slash-bearing IDs remains deferred.

### S2-06 Spring test reorganization

Spring reviewed the scenario and assertion mapping between `60f3548` and `97f9c2c`. The reorganization kept 18 HTTP cases across five suites and 11 cases across three workflow service suites. The full Maven run passed all 45 tests, and the developer confirmed a green run with the documented Compose setup.

- Start with `GameControllerPostgresTest`. Group scenarios by gameplay capability and keep shared Spring startup, disposable PostgreSQL, and HTTP transport setup in test support. Keep cross-capability contention scenarios together.
- Introduce small named fixtures for repeated test data. Keep scenario-specific values and assertions visible in the tests. Define expected HTTP responses independently of production response mappers. Preserve raw payload fixtures where exact JSON, decimals, or NDJSON matters.
- Align unit-test names with the services under test. Review `GameServiceTest` for a move to `SolveServiceTest`.
- Preserve production behavior and existing coverage, including verification of committed state, rejection before dispatch, unknown outcomes after dispatch, and competing actions. Run the full Spring suite against disposable PostgreSQL and report counts and any coverage differences against the accepted 45-test baseline, including 18 HTTP cases.

Two non-blocking test maintainability findings remain. The shared HTTP support still combines lifecycle, transport, and gameplay helpers. A failed cleanup wait in a contention test can mask the original assertion failure.

### S2-03 verification

The Vue reviewer independently passed the build, type check, and 54 tests across four suites. The main session reviewed the implementation and test assertions against the Spring contract and reran all 54 tests successfully. Mounted-app tests verify saved reads on entry and reload, explicit captures, same-session navigation, the Buy snapshot and outcome handling, observed spend, reputation deltas in dispatch order, and preservation of saved stats and both selections after successful and failed investigations.

Mocked Chrome checks covered 1440 × 900 and 360 × 800 before the turn-cost hint was added. The polished mounted app verified the visible and accessible `Costs 1 turn.` hint. Board invalidation and automatic refresh remain deferred to later UX work.

MSW verifies the encoded Buy path for a slash-bearing item ID. End-to-end `%2F` handling at the running Spring connector is deferred to a Spring check with a mocked upstream. This is a contract verification gap for slash-bearing IDs.

### S2-04 manual QA

The [manual observations](DOMAIN.md#manual-upstream-observations) record a run reaching 1,077 points, live purchases, immediate HTTP 410 responses from Messages, Shop, and Investigate at zero lives, and the effect of investigation on ad expiration. The developer observed the same 410 on Buy at zero lives through the upstream API directly. In a separate Spring capture with three lives and no Solve, Buy, Shop, Investigate, and Messages returned 404 after about 53 minutes without upstream requests. The exact expiry threshold, automatic completion transition, and changes to action rules remain follow-up decisions.

## Handoff and status

Use the [review workflow](AGENTS.md#handoff-and-review) and the affected application's conventions. Record the implementation session, verification evidence, and remaining gaps at handoff.

- **Planned** — Listed for future work.
- **Ready** — Dependencies and brief are ready for handoff.
- **In progress** — The implementation session has received the brief.
- **In review** — The implementation and evidence are under review.
- **Polishing** — The implementation session is addressing review findings.
- **Done** — Acceptance criteria are verified and fixes are complete.
- **Blocked** — Record the blocker in the task row or linked note.

## Stage 3 — Automated play

Automated play is the next implementation priority after S2-06 closes Stage 2. Use the service boundaries established in S2-05 when preparing the implementation brief.

| ID | Task | Session / target | Status | Depends on |
| --- | --- | --- | --- | --- |
| S3-01 | Implement a runnable Spring player and measure an initial strategy against the 1,000-point target. | Spring / `apps/backend-spring` | Planned | S2-06 |

Proposed placement: an `automation` package owns the command entry point, run loop, and selection strategy. The runner calls the existing workflow services for Start, Messages, Solve, Shop, and Buy. Each service owns its transaction. The runner publishes structured action events to the CLI. A later HTTP stream can consume the same events. Include the session ID, action, outcome, last known turn and stats, and latest known reputation when available.

Allow one active automated run across launchers that share the database. Acquire the run lock before Start and release it when play stops or the process loses its database connection. Keep the run lock separate from gameplay transaction locks. Game `play_mode` identifies automated sessions, while gameplay `status` can remain `ACTIVE` after the runner has stopped. A dedicated PostgreSQL advisory lock held on a connection for the run is one implementation option. Send upstream requests sequentially with a configurable pause, initially 200 ms, between the completion of one call and dispatch of the next.

For the first slice, use one documented CLI command to start a fresh automated game. Fetch a fresh board, randomly select an unencoded ad, and submit it against that board's snapshot. At each five-turn threshold, fetch the shop and randomly buy one affordable offer when available. Record the random seed and strategy version. Continue until lives reach zero, recording the first turn at or above 1,000 points. If there is no eligible ad or an upstream failure stops play, report the reason and last observed stats. Keep the automated mode visible in persistence and the archive. HTTP launch, reputation investigation, encoded ads, and a Vue screen are follow-ups.

Verify the loop with a mocked upstream, including a successful Solve, a scheduled shop visit, a loss of life, a score crossing 1,000, and exit at zero lives. Verify that a second launch sends no Start and that a failure with an unknown mutation outcome exits without automatically repeating the action. Then measure a small set of independent live runs and report the strategy, session IDs, final scores, stop reasons, and the fraction reaching 1,000.

Add Spring diagnostic logging during Stage 3. Include upstream dispatch and response status, archive writes, session transitions, and persistence outcomes. Include the operation, local session ID, and exchange ID when available. Report a database write as committed only after commit. Keep raw exchange bodies in NDJSON.

Use the random baseline to collect observations across difficulty labels. For the first analysis, report success, failure, and unknown counts per label and estimate success probability from attempts with known outcomes. Review sample sizes before using the estimates in a ranking strategy.

## Test infrastructure follow-up

The Testcontainers follow-up is accepted. Maven and native IntelliJ JUnit each ran 45 tests, including 18 HTTP cases, with zero failures or skips and no Compose setup or `S1_TEST_JDBC_URL`. The developer independently confirmed the one-command Maven run. PostgreSQL 17.12, separate HTTP schemas, both Liquibase starts on the same fresh database, and the existing transaction and advisory-lock assertions were preserved.

A Docker access denial failed the full run and the focused Solve unit suite still passed. Container removal was checked after both successful launchers and a forced startup failure. Cleanup after an assertion failure or a forced teardown failure was not separately exercised. The [Spring README](apps/backend-spring/README.md#verification-on-disposable-postgresql) documents both launchers and manual application startup with Compose.

## Later stages

These are planned slices. Give their implementation tasks IDs and briefs once their scope is ready.

- Implement offline NDJSON import and verify that importing the same game twice restores history without duplicates.
- Revisit encoded ads after the first automated run. Verify the accepted Solve ID format before adding support, then test whether successful solves change `underworld` reputation.
- Build the first analytics view from observed solve attempts.
- Verify both adventures, including responsive and cross-browser play, and prepare the public repository and run instructions.
