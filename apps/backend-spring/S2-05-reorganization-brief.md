# Spring — S2-05 backend reorganization

Reorganize `apps/backend-spring` around gameplay capabilities. Give each workflow an identifiable entry point and make HTTP mapping, transaction ownership, and persistence easy to trace. The accepted Stage 1 and Stage 2 behavior is the baseline for review.

## Before implementation

- Read the [repository guidance](../../AGENTS.md), [Spring conventions](AGENTS.md), [Spring README](README.md), [plan](../../PLAN.md#s2-05-scope-and-checkpoints), and [HTTP contracts](../../DOMAIN.md#stage-1-http-contract).
- Use the accepted baseline `ab09611` (`stage 2 - before refactor`) for comparison throughout the task. The local `origin/main` tracking ref points to this commit.
- Use a fresh implementation session titled **Java Spring — S2-05**. Bring proposed contract changes to the main session. The current scope preserves public paths, parameters, JSON, statuses, and headers. Alternative URLs, optional session filters, and connector support for encoded slashes remain separate decisions.

## Route ownership

All paths are relative to `/api/v1/games`.

| Target owner | Routes |
| --- | --- |
| `game.GameController` | `POST /start`, `GET /{sessionId}/messages`, `POST /{sessionId}/solve/{adId}`, `GET /{sessionId}/shop`, `POST /{sessionId}/shop/buy/{itemId}`, `POST /{sessionId}/investigate/reputation` |
| `game.GameController` | `HEAD /{sessionId}/messages` and `HEAD /{sessionId}/shop` return 405 with `Allow: GET`, with no upstream dispatch or snapshot writes |
| `game.session.GameSessionController` | `GET /{sessionId}` |
| `game.solve.SolveHistoryController` | `GET /{sessionId}/history` |
| `game.purchase.PurchaseHistoryController` | `GET /{sessionId}/shop/history` |
| `game.reputation.ReputationHistoryController` | `GET /{sessionId}/reputation/history` |

Add `game.board.BoardSnapshotsController` as a source placeholder without request mappings. Its future route requires an agreed contract.

## Package and workflow ownership

| Target package | Responsibilities |
| --- | --- |
| `game` | `GameController` parses requests, delegates gameplay, and maps responses. `GameServiceException` carries workflow error codes and an optional attempt ID. |
| `game.session` | `GameSessionService` starts and reads sessions. `GameSessionLocks` acquires action and row locks in the caller's transaction. Keep the session model, stats, repository, and saved session HTTP mapping here. |
| `game.board` | `BoardService.captureBoard` captures a fresh board and sets the current snapshot. Keep board snapshots, ads, repositories, and board response mapping here. |
| `game.solve` | `SolveService` dispatches solves, persists attempts, and reads saved history. Keep the attempt model, repository, Solve request and response, and `SolveHistoryResponse` here. |
| `game.shop` | `ShopService.captureShop` captures fresh offers. Keep the catalog, snapshots, offers, repositories, and shop response here. |
| `game.purchase` | `PurchaseService` handles Buy and saved purchase history. Keep attempt persistence, purchase stats, payload mapping, and Buy and history HTTP records here. Purchase uses the selected Shop offer. |
| `game.reputation` | `ReputationService` investigates and reads saved observations. Keep the model, repository, and shared `ReputationObservationResponse` here. |
| `game.http` | `GameErrorHandler` centralizes mapping of workflow and input errors to existing HTTP statuses and `ErrorResponse` JSON. |
| `integration.mugloar` | `MugloarClient` and supporting request, result, failure, metadata, and archive types own the external API and NDJSON exchange capture. |
| `infrastructure.http` | `HttpTransport`, `HttpResponse`, and `HttpBodyReadException` own outbound HTTP. |
| `infrastructure.http.binding` | `CanonicalUuidParser` parses canonical UUIDs. Game HTTP code maps invalid input to `INVALID_REQUEST`. |

Use names such as `captureBoard`, `captureShop`, and `readSolveHistory` to show whether a workflow sends an upstream request or reads PostgreSQL. Place upstream payload mapping near the capability that owns the values. Keep shared scalar parsing where used and expose cross-package types as required by their callers.

## Implementation checkpoints

1. **Session.** Move `GameSession`, `GameStats`, and the repository to `game.session`. Extract start and saved-session reads from `GameService` into the session workflow and separate workflow ownership from shared lock acquisition. Move the saved-session handler and update imports for the remaining callers. Verify Start, saved-session reads, and existing contention behavior. Keep the upstream client and UUID parser in their current packages for this checkpoint. Expose only the shared methods needed across packages to avoid a dependency from the session feature back to the gameplay controller or service.
2. **Board.** Move the board persistence types and extract board capture. Add the unmapped snapshot-read placeholder. Verify snapshot selection, explicit HEAD handling, and the board-to-Solve path.
3. **Solve.** Move the Solve workflow, attempts, and saved history handler. Verify the selected ad, committed stats and attempts, and existing error and contention behavior.
4. **Shop.** Move the shop workflow and saved purchase history handler. Verify the snapshot and offer relationships, purchase outcomes, selection invalidation, and HEAD behavior.
5. **Reputation.** Move the reputation workflow and saved history handler. Verify exact decimal values, history order, and shared action contention.
6. **Common boundaries.** Move the upstream client and UUID parser, centralize HTTP errors, and update README and navigation links. Verify canonical UUID binding, existing HTTP statuses and response shapes, encoded upstream paths, raw archived bodies, and exchange ordering. Move a shared HTTP helper earlier if a new saved-read controller needs it to preserve existing error handling.
7. **Final verification.** Review test organization with the main session. Retain shared HTTP and PostgreSQL setup and cross-capability contention checks. Run the full suite against disposable PostgreSQL using the [Spring verification instructions](README.md#verification-on-disposable-postgresql).

Keep each checkpoint buildable through the normal application entry point. Preserve advisory-lock acquisition before the session row lock, action-specific eligibility checks, and commit or rollback behavior. Report changed files and focused verification after each package. Hand off the Session checkpoint for Spring review before starting Board.

## Acceptance and handoff

- Preserve the existing HTTP contract and NDJSON format, metadata, raw bodies, and per-session dispatch ordering.
- Preserve session lifecycle and stats, snapshot invalidation, archive correlation, exact reputation values, and saved history ordering. Keep saved reads read-only and free of upstream calls.
- Preserve current Liquibase changelog contents, paths, IDs, authors, and order. Verify schema validation and Liquibase restart. The accepted S2-02 run recorded 45 passing Spring tests, including 18 PostgreSQL HTTP cases, and nine changesets on first startup with zero on restart.
- Preserve tests that prove Buy, Solve, and investigation contend before a second dispatch and that saved history remains available during an investigation. Keep committed-state assertions independent of the request transaction.
- Report the baseline commit, affected entry points, checks actually run, pass/fail/skip counts, unresolved findings, and any decisions needed from the main session. Keep automated play and new HTTP contracts in their own tasks.


## Session checkpoint handoff

Implemented against `ab09611`. `GameController.start` delegates to
`game.session.GameSessionService.startManualGame`. `GameSessionController.session` delegates to
`readSession` in a read-only transaction. The session entity, stats, repository, and response live
in `game.session`. Board, Solve, Shop, and reputation use `GameSessionLocks` inside their existing
transactions. Action locking still takes the advisory lock before the row lock.

`game.http.GameErrorHandler` and `ErrorResponse` were moved into the shared HTTP boundary at this
checkpoint so both controllers use the existing status and JSON mapping. The upstream client and
UUID parser retain their package locations. No contract decision is needed for this checkpoint.

Ran `mvnw.cmd clean test` with JDK 25.0.1 against disposable PostgreSQL 17.12. All 45 tests passed,
including 18 PostgreSQL HTTP cases, with zero failures, errors, or skips. The HTTP suite checked
Start, successful and invalid saved-session reads, action contention before dispatch, and a saved
history read during investigation. Hibernate validated the schema on startup and restart.
Liquibase applied nine changesets on the first startup and zero on restart. The Compose project
and volume were removed after verification. The baseline diff has no resource changes.

Session is ready for Spring review. Board is pending that review.

### Spring review of Session

Session passes Spring review against `ab09611`. Start retains its route, created response and write transaction. Saved session retains its route, response and error codes through the shared advice and the read-only service method. The lock implementation retains advisory-before-row acquisition and the existing workflow-specific eligibility checks. Spring reviewed the working diff including the untracked moved sources and confirmed no changes under the migration resources.

The saved Surefire reports show 45 tests, including 18 PostgreSQL HTTP cases, with zero failures, errors or skips. Spring checked `git diff --check` and did not rerun Maven. Board can proceed.

### Board checkpoint handoff

Continue in the same implementation session with the Board checkpoint only. Keep the existing Messages GET and HEAD handlers in `GameController`. Extract `BoardService.captureBoard` as a single transactional entry point and move the board entity, ad and repository types into `game.board`. Give Board ownership of ad payload mapping and update Solve's imports and lookup without moving the Solve workflow. Add the unmapped `BoardSnapshotsController` placeholder. Verify that capture saves and selects a snapshot, including an empty board, that HEAD sends no upstream request and writes no snapshot, and that Solve can still use a selected ad from the captured board. Record the verification and return the checkpoint for review.

Keep the temporary cross-package UUID parsing and scoped controller advice under review as more saved-read controllers are added. Consolidate their wiring at the common boundaries checkpoint so new controllers inherit the existing JSON error contract.


### Board checkpoint implementation and review evidence

Implemented against `ab09611` with the reviewed Session changes in place. `GameController.messages`
delegates to `game.board.BoardService.captureBoard`, which holds the session row lock through
transaction completion and saves the snapshot and ads before selecting the snapshot. The Messages
GET and explicit HEAD mappings stay in `GameController`. Board persistence types, ad payload mapping,
and `BoardResponse` live in `game.board`. `BoardSnapshotsController` is an unmapped source placeholder.

`GameService.solve` uses `BoardAdRepository.findSelected` to look up the ad in the requested snapshot
only if it belongs to the session and is still current. The query fetches the snapshot so Solve can
use its archive exchange ID. The Solve workflow and transaction remain in `GameService`.

With JDK 25.0.1, used a unique Compose project and set `POSTGRES_PORT` to `55439` and
`S1_TEST_JDBC_URL` to the corresponding loopback PostgreSQL URL. Ran
`docker compose -p $testProject up -d --wait postgres`, `mvnw.cmd clean test`, and
`docker compose -p $testProject down --volumes`. PostgreSQL 17.12 ran all 18 HTTP cases.
The full suite finished with 45 passed, 0 failed, and 0 skipped, including the Liquibase restart check.
`git diff --check ab09611` passed, and the baseline diff showed no resource changes.

The HTTP tests verified that GET saves and selects both populated and empty snapshots, that HEAD
returns 405 with `Allow: GET` with no extra upstream dispatch or snapshot write, and that Solve
dispatches the captured ad and commits its attempt and session changes. The tests checked persisted
state after the HTTP responses. No unresolved Board findings or contract decisions. Ready for Spring
review before the Solve checkpoint.

### Spring review of Board

Board passes Spring review against `ab09611`. Messages retains its GET response and cache header, and HEAD retains its 405 response and Allow header. Capture owns one write transaction and holds the session row lock through completion. The new selected-ad query preserves the prior session, current snapshot, requested snapshot and ad checks. It fetches the snapshot so the Solve archive still links to the original Messages exchange. The board snapshot controller has no request mappings.

Reviewed the HTTP assertions for committed populated and empty snapshots, HEAD without extra writes or dispatch, stale selection, and Solve from a captured board. Surefire reports show 45 passing tests, including 18 PostgreSQL HTTP cases, with zero failures, errors or skips. Spring checked the baseline diff and migration paths and did not rerun Maven. Solve can proceed.

### Solve checkpoint handoff

Continue in the same implementation session with the Solve checkpoint only. Move the remaining Solve workflow from `GameService` into `game.solve.SolveService`, along with `SolveAttempt`, its repository, and the Solve HTTP records. Keep the POST route in `GameController`. Rename `HistoryResponse` to `SolveHistoryResponse` and move `GET /api/v1/games/{sessionId}/history` to `SolveHistoryController`. Include that controller in the existing game error advice. Update tests and references and remove `GameService` once its remaining callers have been moved.

Preserve the service-owned write transaction, advisory-then-row lock order, active session and lives checks, and the selected-ad query from Board. Keep the archived reference to the Messages exchange UUID, including for older snapshots with distinct local IDs. Preserve the existing outcome and error behavior, including commit of recorded failed attempts, board invalidation after dispatch, and preservation of the current shop. Keep saved history read-only and ordered by dispatch with the existing JSON contract.

Verify the POST and history GET over HTTP on disposable PostgreSQL. Check the selected ad, response and committed attempt and session state, error and contention behavior before dispatch, unknown outcomes after dispatch, and history order. Run the existing regression suite and append evidence. Return Solve for Spring review before starting Shop.


### Solve checkpoint implementation and review evidence

Implemented against `ab09611` with the reviewed Session and Board changes in place. The Solve
workflow, attempt entity and repository, and HTTP records now live in `game.solve`. The POST
entry point is `GameController.solve`, which delegates to `SolveService.solve`. The saved GET
entry point is `SolveHistoryController.history`, which delegates to the read-only
`SolveService.readSolveHistory` and shares the existing game error advice. The old
`GameService` has been removed.

The write transaction still takes the advisory lock before the session row lock via
`GameSessionLocks` and uses the selected-ad query. Solve links to the Messages exchange UUID,
including when it differs from a legacy snapshot's local ID. Recorded unknown outcomes still
commit before the HTTP error, and dispatched outcomes invalidate the board selection. The HTTP
tests now also assert the committed exchange UUID and dispatch order for observed and unknown
attempts. Existing checks cover the selected ad, committed session state, stale selections,
contention before dispatch, and saved history JSON and order without upstream calls.

With JDK 25.0.1, set `POSTGRES_PORT` to `55439` and `S1_TEST_JDBC_URL` to the disposable PostgreSQL
JDBC URL. Ran `docker compose -p $testProject up -d --wait postgres`, `mvnw.cmd clean test`, and
`docker compose -p $testProject down --volumes` using a unique project. All 45 tests passed with
0 failures and 0 skips, including 18 PostgreSQL 17.12 HTTP cases and the Liquibase restart check.
`git diff --check ab09611` passed, and the baseline diff showed no resource changes.

No unresolved Solve findings or contract decisions. Ready for Spring review before Shop.

### Spring review of Solve

Solve passes Spring review against `ab09611`. The POST still delegates to one write transaction and preserves the eligibility checks, lock order, archive reference to the Messages exchange, and commit of recorded unknown outcomes before returning an HTTP error. The read-only history route uses the existing JSON and error mapping. Its repository still fetches the selected ad and board snapshot and orders attempts by dispatch. No migration resources changed.

Reviewed the committed-state, conflict and archive-correlation assertions. Surefire reports show 45 passing tests, including 18 PostgreSQL HTTP cases, with zero failures, errors or skips. The Spring reviewer ran `git diff --check ab09611` and did not rerun Maven. Shop can proceed.

### Shop checkpoint handoff

Continue in the same implementation session with Shop only. Move `ShopService` and the shop HTTP records into `game.shop`, alongside the existing persistence types. Give Shop ownership of offer and purchase payload mapping. Keep the Shop GET, explicit HEAD and Buy POST in `GameController`. Rename `fetchShop` to `captureShop`. Move `GET /api/v1/games/{sessionId}/shop/history` to `PurchaseHistoryController`, include it in the shared game error advice, and keep the saved read read-only.

Preserve offered price and name, catalog description handling, the approved eligibility and lock order, and validation of the selected snapshot and item. A dispatched Buy must continue to record its outcome and invalidate both current selections. Rejections before dispatch preserve both selections. Preserve observed stats, including valid upstream rejections, and committed unknown attempts and their error mapping. Keep the existing HTTP response shapes, cache header, HEAD behavior and archive correlation.

Run the existing regression suite on disposable PostgreSQL. Review the HTTP assertions for capture, HEAD, Buy, purchase history, committed state, and cross-workflow contention. Append the commands, results and findings. Return Shop for Spring review before starting Reputation.


### Shop checkpoint implementation and review evidence

Implemented against `ab09611` with the reviewed Session, Board, and Solve changes in place.
`GameController` retains Shop GET, explicit HEAD, and Buy POST. Shop GET delegates to
`game.shop.ShopService.captureShop`, and Buy delegates to `ShopService.buy`. The Shop HTTP
records and offer and purchase payload mapping now live beside the Shop persistence types.
`PurchaseHistoryController.purchaseHistory` delegates to the read-only
`ShopService.readPurchaseHistory` and uses the shared game JSON error advice.

Capture still holds the session row lock through transaction completion. Buy acquires the
advisory lock before the row lock. Dispatched outcomes commit their attempt with the offered
name and price and clear both selections. Pre-dispatch rejections preserve both selections.
The HTTP tests check curated descriptions, observed offer values, the cache header and HEAD
behavior, Buy contention with Solve and investigation, observed and unknown outcomes, and
saved history in dispatch order. Added checks for committed capture selection, the unknown
attempt's exchange UUID, and malformed and unknown session IDs on the moved history route.

With JDK 25.0.1, set `POSTGRES_PORT` to `55439` and `S1_TEST_JDBC_URL` to the matching PostgreSQL
JDBC URL. Ran `docker compose -p $testProject up -d --wait postgres`, `mvnw.cmd clean test`, and
`docker compose -p $testProject down --volumes` using a unique project. All 45 tests passed with
0 failures and 0 skips, including 18 PostgreSQL 17.12 HTTP cases and the Liquibase restart check.
`git diff --check ab09611` passed, and the baseline diff showed no resource changes.

No unresolved Shop findings or contract decisions. The running connector's handling of
slash-bearing item IDs remains deferred under the existing contract. Ready for Spring
review before Reputation.

### Spring review of Shop

Shop passes Spring review against `ab09611`. Capture and Buy retain their service-owned transactions and existing lock order. The moved payload mapping preserves offer values and purchase stat handling. The saved history controller retains the response and error shapes and loads history in a read-only transaction. Reviewed HTTP assertions for HEAD without dispatch or writes, offer and catalog data, contention before dispatch, recorded outcomes, exchange correlation and committed selections. No migration resources changed. Connector handling of slash-bearing IDs remains deferred.

Surefire reports show 45 passing tests, including 18 PostgreSQL HTTP cases, with zero failures, errors or skips. Spring ran `git diff --check ab09611` and did not rerun Maven. Reputation can proceed.

### Reputation checkpoint handoff

Continue in the same implementation session with Reputation only. Move `ReputationService` and its response record alongside the observation persistence types in `game.reputation`. Rename the response record to `ReputationObservationResponse`. Keep the investigation POST in `GameController` and move the saved history GET to `ReputationHistoryController` with the existing game error advice. Both routes continue to use the same observation shape. Move reputation field mapping into the feature where appropriate and retain exact decimal parsing at the client boundary.

Preserve the investigation write transaction, advisory-before-row lock order, eligibility at zero lives and after local closure when an upstream ID exists, and capture of the saved turn before dispatch. Keep one observation per valid archived response and preserve stats, lifecycle and both selections on success and failure. Keep saved history read-only and free of upstream calls, with a bare array in dispatch order.

Run the existing regression suite on disposable PostgreSQL. Verify exact decimal and nullable turn round trips, archive correlation, committed history, session state, error mapping and contention before a second dispatch. Append the commands, results and findings. Return Reputation for Spring review before starting Common boundaries.


### Reputation checkpoint implementation and review evidence

Implemented against `ab09611` with the reviewed checkpoints in place. The investigation POST
stays in `GameController` and delegates to `game.reputation.ReputationService.investigateReputation`.
`ReputationHistoryController.reputationHistory` delegates to the read-only
`ReputationService.readReputationHistory` and uses the shared JSON error advice. Both routes
use `ReputationObservationResponse`, and history remains a bare array in dispatch order.

Reputation owns observation field mapping. The upstream client still parses floating-point JSON
as exact decimals. Investigation still acquires the advisory lock before the row lock and reads
the saved turn before dispatch. Sessions with an upstream ID remain eligible at zero lives or
after local closure. The HTTP suite covers exact decimal and nullable turn round trips, raw
archive correlation, committed history, unchanged saved session and selections after success
and failure, malformed and unknown session IDs, and contention before a second dispatch. It
also checks that saved history remains available while investigation holds the action lock.

With JDK 25.0.1, set `POSTGRES_PORT` to `55439` and `S1_TEST_JDBC_URL` to the matching PostgreSQL
JDBC URL. Ran `docker compose -p $testProject up -d --wait postgres`, `mvnw.cmd clean test`, and
`docker compose -p $testProject down --volumes` with a unique project. All 45 tests passed with
0 failures and 0 skips, including 18 PostgreSQL 17.12 HTTP cases and the Liquibase restart check.
`git diff --check ab09611` passed. The baseline diff showed no resource or upstream-client changes.

No unresolved Reputation findings or contract decisions. Ready for Spring review before Common
boundaries.

### Spring review of Reputation

Reputation passes Spring review against `ab09611`. The POST still holds the action and session row locks through transaction completion and captures the saved turn before dispatch. The history controller calls a read-only service and returns the same bare array with explicit nulls and exact decimal values. Both routes use the existing error contract. Reviewed the assertions for archive correlation, eligibility, contention, preserved session state, and committed history. The upstream client and migration resources have no baseline changes at this checkpoint.

Surefire reports show 45 passing tests, including 18 PostgreSQL HTTP cases, with zero failures, errors or skips. Spring ran `git diff --check ab09611` and did not rerun Maven. Common boundaries can proceed.

### Common boundaries checkpoint handoff

Continue in the same implementation session with Common boundaries only. Move the upstream integration and its archive types to `integration.mugloar` and rename the client to `MugloarClient`. Preserve configuration keys, upstream methods and encoded paths, operation names in NDJSON, raw bodies and failure metadata, per-session exchange ordering, and exact reputation parsing. Keep outbound transport under `infrastructure.http`.

Move canonical UUID parsing to `infrastructure.http.binding.CanonicalUuidParser`. Consolidate the repeated game HTTP translation to `INVALID_REQUEST` while keeping the parser independent of gameplay. Keep error advice scoped to the game controllers and preserve binding and error JSON for all current routes. Review the remaining shared payload helpers so their placement reflects their callers. Update README and affected links.

Run the existing suite on disposable PostgreSQL. Check invalid IDs and bodies through HTTP, both explicit HEAD handlers, the agreed routes and JSON, and the real-client archive capture assertions. Verify Liquibase startup and restart and confirm the baseline diff contains no migration changes. Append commands and results and return for Spring review. Test suite reorganization remains a separate decision with the main session.


### Common boundaries checkpoint implementation and review evidence

Implemented against `ab09611` with the reviewed gameplay checkpoints in place. `MugloarClient`,
its request, result, failure and metadata types, and the exchange archive now live in
`integration.mugloar`. A source comparison against the baseline confirmed that the integration
changes consist of package and client renaming and import ordering. Configuration keys,
outbound transport, and Liquibase resources match the baseline.

`infrastructure.http.binding.CanonicalUuidParser` owns canonical parsing. All five game
controllers use `game.http.GameRequestIds` to translate malformed IDs to `INVALID_REQUEST`.
The existing controller-scoped `GameErrorHandler` continues to handle error JSON and malformed
bodies. Shared payload helpers stay in `game` because Start and Solve share stats mapping and
multiple gameplay capabilities share scalar validation. Solve supplies its own success field
name. Updated the Spring README links. Integration tests followed the package move for
package-private access and retain their suite names and scenarios.

With JDK 25.0.1, set `POSTGRES_PORT` to `55439` and `S1_TEST_JDBC_URL` to the matching PostgreSQL
JDBC URL. Ran `docker compose -p $testProject up -d --wait postgres`, `mvnw.cmd clean test`, and
`docker compose -p $testProject down --volumes` with a unique project. All 45 tests passed with
0 failures and 0 skips, including 18 PostgreSQL 17.12 HTTP cases. The suite checked malformed
IDs and bodies, both HEAD handlers, saved history JSON, encoded upstream paths, raw archive
bodies and failure metadata, dispatch ordering, and exact reputation decimals. Liquibase
applied nine changesets on startup and zero on restart with Hibernate schema validation.
`git diff --check ab09611` passed.

No unresolved Common boundaries findings or contract decisions. Ready for Spring review.
Test suite reorganization remains a separate decision with the main session.

### Spring review of Common boundaries and final handoff

Common boundaries passes Spring review against `ab09611`. The client and archive sources match the baseline after normalizing package and client names and import order. Configuration, outbound transport and migration resources match the baseline. All five game controllers use the shared UUID translation and are covered by the game-scoped error advice. The README points to the new entry points.

The Spring reviewer checked the working diff and the saved Surefire reports. The implementer's clean run on disposable PostgreSQL reports 45 passing tests, including 18 HTTP cases, with zero failures, errors or skips. The Liquibase report confirms nine changesets on first startup and zero on restart. The reviewer ran `git diff --check ab09611` and did not rerun Maven. Updated the Spring conventions with checkable rules for capability naming, integration placement and shared request binding. Check their application in the next implementation session.

All implementation checkpoints pass Spring review. The main session owns final acceptance and the decision about further test suite organization. No contract decision blocks acceptance of the reviewed code. The existing encoded-slash connector verification gap remains deferred.


### Purchase polishing implementation and review evidence

`GameController.buy` delegates to `game.purchase.PurchaseService.buy`. The saved GET remains at
`/{sessionId}/shop/history` under the game API base path and delegates from
`game.purchase.PurchaseHistoryController` to `PurchaseService.readPurchaseHistory`. The same game
HTTP advice covers both routes. Purchase owns its HTTP records, attempt persistence types,
outcome payload mapping, write transaction, and read-only history transaction. Shop owns the
catalog, snapshots, offers, and capture. Purchase uses the Shop offer repository and entity to
retain the selected offer's observed name and price. Shop has no dependency on Purchase.

With JDK 25.0.1 and disposable PostgreSQL 17.12, set `POSTGRES_PORT` to `55439` and
`S1_TEST_JDBC_URL` to the matching PostgreSQL JDBC URL. Ran
`docker compose -p $testProject up -d --wait postgres`, `mvnw.cmd clean test`, and
`docker compose -p $testProject down --volumes` with a unique project. All 45 tests passed with
0 failures and 0 skips, including 18 PostgreSQL HTTP cases. The cases verified accepted,
rejected, and unknown Buy outcomes, archive correlation, committed stats and attempts,
historical prices and dispatch order, selection preservation before dispatch, and clearing both
selections after dispatch. Contention checks verified rejection before a second dispatch.

Hibernate schema validation and the Liquibase restart check passed. The resource diff against
`ab09611` is empty, and `git diff --check ab09611` passed. Updated the Spring README links.
No unresolved findings or contract decisions. Ready for Spring review.

### Spring review of Purchase polishing

Purchase polishing passes Spring review. `PurchaseService` owns the Buy write and history read transactions. The dependency runs from Purchase to Shop through the selected offer and its repository. Buy and history keep their existing routes and game error advice. The workflow preserves pre-dispatch selections, clears both selections after dispatch, and commits recorded unknown attempts with their exchange reference. History retains the observed offer values and dispatch order. The baseline diff has no migration resource changes.

Reviewed committed-state and contention assertions and confirmed the implementer's Surefire results of 45 passed, including 18 PostgreSQL HTTP cases, with zero failures, errors or skips. Liquibase applied nine changesets on startup and zero on restart. Spring ran `git diff --check ab09611` and did not rerun Maven. S2-05 is ready for main-session acceptance. The developer's Spring and Vue walkthrough preceded the Purchase split. The final split has automated HTTP and PostgreSQL verification.
