# Spring — S2-05 backend reorganization

Reorganize `apps/backend-spring` around gameplay capabilities. Give each workflow an identifiable entry point and make HTTP mapping, transaction ownership, and persistence easy to trace. The accepted Stage 1 and Stage 2 behavior is the baseline for review.

## Before implementation

- Read the [repository guidance](../../AGENTS.md), [Spring conventions](AGENTS.md), [Spring README](README.md), [plan](../../PLAN.md#s2-05-scope-and-checkpoints), and [HTTP contracts](../../DOMAIN.md#stage-1-http-contract).
- After the developer commits and pushes the accepted gameplay baseline, record the commit hash in the handoff. Use that revision for comparison throughout the task.
- Use a fresh implementation session titled **Java Spring — S2-05**. Bring proposed contract changes to the main session. The current scope preserves public paths, parameters, JSON, statuses, and headers. Alternative URLs, optional session filters, and connector support for encoded slashes remain separate decisions.

## Route ownership

All paths are relative to `/api/v1/games`.

| Target owner | Routes |
| --- | --- |
| `game.GameController` | `POST /start`, `GET /{sessionId}/messages`, `POST /{sessionId}/solve/{adId}`, `GET /{sessionId}/shop`, `POST /{sessionId}/shop/buy/{itemId}`, `POST /{sessionId}/investigate/reputation` |
| `game.GameController` | `HEAD /{sessionId}/messages` and `HEAD /{sessionId}/shop` return 405 with `Allow: GET`, with no upstream dispatch or snapshot writes |
| `game.session.GameSessionController` | `GET /{sessionId}` |
| `game.solve.SolveHistoryController` | `GET /{sessionId}/history` |
| `game.shop.PurchaseHistoryController` | `GET /{sessionId}/shop/history` |
| `game.reputation.ReputationHistoryController` | `GET /{sessionId}/reputation/history` |

Add a board snapshot read controller when its route has an agreed contract.

## Package and workflow ownership

| Target package | Responsibilities |
| --- | --- |
| `game` | `GameController` parses requests, delegates gameplay, and maps responses. `GameServiceException` carries workflow error codes and an optional attempt ID. |
| `game.session` | `GameSessionService` starts and reads sessions. `GameSessionLocks` acquires action and row locks in the caller's transaction. Keep the session model, stats, repository, and saved session HTTP mapping here. |
| `game.board` | `BoardService.captureBoard` captures a fresh board and sets the current snapshot. Keep board snapshots, ads, repositories, and board response mapping here. |
| `game.solve` | `SolveService` dispatches solves, persists attempts, and reads saved history. Keep the attempt model, repository, Solve request and response, and `SolveHistoryResponse` here. |
| `game.shop` | `ShopService.captureShop` captures fresh offers. The service also handles Buy and reads purchase history. Keep the catalog, snapshots, offers, purchase attempts, repositories, and HTTP records here. |
| `game.reputation` | `ReputationService` investigates and reads saved observations. Keep the model, repository, and shared `ReputationObservationResponse` here. |
| `game.http` | `GameErrorHandler` centralizes mapping of workflow and input errors to existing HTTP statuses and `ErrorResponse` JSON. |
| `integration.mugloar` | `MugloarClient` and supporting request, result, failure, metadata, and archive types own the external API and NDJSON exchange capture. |
| `infrastructure.http` | `HttpTransport`, `HttpResponse`, and `HttpBodyReadException` own outbound HTTP. |
| `infrastructure.http.binding` | `CanonicalUuidParser` parses canonical UUIDs. Game HTTP code maps invalid input to `INVALID_REQUEST`. |

Use names such as `captureBoard`, `captureShop`, and `readSolveHistory` to show whether a workflow sends an upstream request or reads PostgreSQL. Place upstream payload mapping near the capability that owns the values. Keep shared scalar parsing where used and expose cross-package types as required by their callers.

## Implementation checkpoints

1. Move the upstream client and UUID parser. Verify canonical UUID binding, archive metadata, encoded upstream paths, raw outcome bodies, and exchange order.
2. Move gameplay entities, repositories, and services by capability. Keep each transaction at its workflow entry point. Preserve advisory-lock acquisition before the session row lock, action-specific eligibility checks, and existing commit or rollback behavior. Verify persistence and contention.
3. Move saved reads to the target controllers and centralize HTTP errors. Update the Spring README and affected navigation links. Verify the routes through HTTP, including response shapes, explicit nulls, error codes, and HEAD behavior.
4. Review test organization with the main session. If reorganizing tests, retain shared PostgreSQL and HTTP setup and preserve the cross-capability contention scenarios. Run the full suite against disposable PostgreSQL using the [Spring verification instructions](README.md#verification-on-disposable-postgresql).

## Acceptance and handoff

- Preserve the existing HTTP contract and NDJSON format, metadata, raw bodies, and per-session dispatch ordering.
- Preserve session lifecycle and stats, snapshot invalidation, archive correlation, exact reputation values, and saved history ordering. Keep saved reads read-only and free of upstream calls.
- Preserve current Liquibase changelog contents, paths, IDs, authors, and order. Verify schema validation and Liquibase restart. The accepted S2-02 run recorded 45 passing Spring tests, including 18 PostgreSQL HTTP cases, and nine changesets on first startup with zero on restart.
- Preserve tests that prove Buy, Solve, and investigation contend before a second dispatch and that saved history remains available during an investigation. Keep committed-state assertions independent of the request transaction.
- Report the baseline commit, affected entry points, checks actually run, pass/fail/skip counts, unresolved findings, and any decisions needed from the main session. Keep automated play and new HTTP contracts in their own tasks.
