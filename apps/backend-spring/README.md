# Spring gameplay and persistence

Use JDK 25 and Docker Compose. Run these commands from `apps/backend-spring`.

```powershell
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run
```

In IntelliJ, import `pom.xml` as a Maven project, select JDK 25, set the run configuration working directory to `apps/backend-spring`, and run `dev.mugloar.backend.BackendApplication` with the VM option `-Duser.timezone=UTC`. Maven sets the same option for the application and tests because PostgreSQL JDBC sends the JVM time zone during connection startup and the container can reject legacy host time zone names. PostgreSQL listens on loopback. Set `POSTGRES_PORT` for both Compose and Spring if port 5432 is in use. Spring applies the [Liquibase master changelog](src/main/resources/db/changelog/db.changelog-master.xml) and then Hibernate validates the mapping. Spring initializes session, board, solve, and shop persistence at startup.

## Verification on disposable PostgreSQL

Use a fresh Compose project and an unused port. The migration test requires an empty public schema. It starts Spring twice, validates the Hibernate mapping on both starts, and compares Liquibase history including checksums. Each HTTP suite starts its own Spring application on an ephemeral loopback port and creates a unique temporary schema. The gameplay tests use a mocked upstream client and read committed state independently of HTTP requests. The reputation archive scenario delegates to a real client pointed at a loopback stub. Maven skips the PostgreSQL tests when `S1_TEST_JDBC_URL` is unset.

```powershell
$env:POSTGRES_PORT = '55432'
$env:S1_TEST_JDBC_URL = "jdbc:postgresql://127.0.0.1:${env:POSTGRES_PORT}/mugloar"
$testProject = "mugloar-s1-$([guid]::NewGuid().ToString('N'))"
docker compose -p $testProject up -d --wait postgres
.\mvnw.cmd test
docker compose -p $testProject down --volumes
Remove-Item Env:S1_TEST_JDBC_URL, Env:POSTGRES_PORT
```

The [startup test](src/test/java/dev/mugloar/backend/persistence/LiquibaseChangelogPostgresTest.java) exercises the same application entry point used by IntelliJ. Session mappings are in [game/session](src/main/java/dev/mugloar/backend/game/session). Board mappings are in [game/board](src/main/java/dev/mugloar/backend/game/board). Solve history mappings are in [game/solve](src/main/java/dev/mugloar/backend/game/solve).

S1-01a was reverified with Java 25.0.1 on disposable PostgreSQL 17.12 started through Docker Compose. The startup test passed with four changesets applied on the first start and zero on restart. All four `DATABASECHANGELOG` rows recorded `codex` as the author after the one-time baseline correction.

Run the five PostgreSQL HTTP suites while the disposable database is running and `S1_TEST_JDBC_URL` is set. Use any single class name to run that suite on its own.

- [Session and board](src/test/java/dev/mugloar/backend/game/SessionBoardPostgresTest.java)
- [Solve and history](src/test/java/dev/mugloar/backend/game/SolvePostgresTest.java)
- [Shop and purchase history](src/test/java/dev/mugloar/backend/game/ShopPurchasePostgresTest.java)
- [Reputation and observation history](src/test/java/dev/mugloar/backend/game/ReputationPostgresTest.java)
- [Shared action contention](src/test/java/dev/mugloar/backend/game/GameActionContentionPostgresTest.java)

```powershell
.\mvnw.cmd "-Dtest=SessionBoardPostgresTest,SolvePostgresTest,ShopPurchasePostgresTest,ReputationPostgresTest,GameActionContentionPostgresTest" test
```

## Manual gameplay API and service

[GameController](src/main/java/dev/mugloar/backend/game/GameController.java) serves the gameplay routes in the [Stage 1 HTTP API](../../DOMAIN.md#stage-1-http-contract) under `/api/v1/games`. Session and snapshot IDs use [canonical UUID syntax](src/main/java/dev/mugloar/backend/infrastructure/http/binding/CanonicalUuidParser.java). [GameRequestIds](src/main/java/dev/mugloar/backend/game/http/GameRequestIds.java) translates malformed IDs for the gameplay and saved-read controllers. Malformed IDs return `400 INVALID_REQUEST` and unknown session UUIDs return `404 SESSION_NOT_FOUND`. Ad IDs are opaque strings. An explicit board fetch can still dispatch when an active session has zero lives.

[GameSessionService](src/main/java/dev/mugloar/backend/game/session/GameSessionService.java) starts manual games and restores saved state through [GameSessionController](src/main/java/dev/mugloar/backend/game/session/GameSessionController.java). [BoardService](src/main/java/dev/mugloar/backend/game/board/BoardService.java) captures and selects notice boards. [SolveService](src/main/java/dev/mugloar/backend/game/solve/SolveService.java) submits solves and reads saved attempts in archive dispatch order for [SolveHistoryController](src/main/java/dev/mugloar/backend/game/solve/SolveHistoryController.java). Session and history reads use read-only transactions against PostgreSQL.

Board capture and solve both lock the session row through commit. Buy, Solve, and reputation investigation use [GameSessionLocks](src/main/java/dev/mugloar/backend/game/session/GameSessionLocks.java) to acquire a transaction-scoped PostgreSQL advisory lock before the session row lock. A competing Solve gets `SOLVE_IN_PROGRESS` and a competing Buy gets `ACTION_IN_PROGRESS` before dispatch. Each dispatched solve saves its attempt, clears the current board, and applies any session changes together. Recorded upstream errors commit before the service returns the error with its attempt ID. The exchange archive is written outside the database transaction. If the database commit fails after dispatch, the archive retains the exchange for future recovery.

The current-board changeset adds a nullable reference on `game_session`. Capturing a board sets it, including for an empty board. A dispatched solve clears it, including when the outcome is unknown. Existing sessions start with an unset reference and need a fresh board before solving. Historical snapshots stay available for attempt history.

`BoardService.captureBoard` is the only service operation that calls Messages. A new snapshot uses the Messages exchange UUID as its local ID. The Solve archive entry uses that Messages exchange UUID as its `snapshotId`, including when the selected snapshot has an older, distinct local ID.

An `HTTP_STATUS` solve failure with status 404 interrupts the session with `UPSTREAM_NOT_FOUND`. Transport and outcome archive failures keep the session active and record `UPSTREAM_ERROR` with the observed status, including 404. A request archive failure leaves the current board available because the client stops before dispatch.

The [session](src/test/java/dev/mugloar/backend/game/session/GameSessionServiceTest.java), [board](src/test/java/dev/mugloar/backend/game/board/BoardServiceTest.java), and [Solve](src/test/java/dev/mugloar/backend/game/solve/SolveServiceTest.java) unit tests use mocks and run without PostgreSQL.

```powershell
.\mvnw.cmd "-Dtest=GameSessionServiceTest,BoardServiceTest,SolveServiceTest" test
```

## Shop and purchase history

[ShopService](src/main/java/dev/mugloar/backend/game/shop/ShopService.java) captures and selects shop snapshots. [PurchaseService](src/main/java/dev/mugloar/backend/game/purchase/PurchaseService.java) dispatches Buy against the selected shop offer and reads saved purchases for [PurchaseHistoryController](src/main/java/dev/mugloar/backend/game/purchase/PurchaseHistoryController.java). The [Stage 2 HTTP contract](../../DOMAIN.md#stage-2-http-contract-for-review) defines the routes and response examples. Shop IDs match the listing's archive exchange UUID. Each attempt links to the selected offer, which retains its observed name and price.

A dispatched Buy clears both current snapshots. The attempt and any returned stat changes commit together, including when the recorded outcome is unknown. A dispatched Solve clears the board and keeps the current shop available while the session remains eligible. The PostgreSQL HTTP suite includes the Shop and Buy workflows.

## Reputation and saved observations

[ReputationService](src/main/java/dev/mugloar/backend/game/reputation/ReputationService.java) captures one archived observation per valid investigation. [ReputationHistoryController](src/main/java/dev/mugloar/backend/game/reputation/ReputationHistoryController.java) returns saved observations in dispatch order. Investigation preserves the saved session and both snapshot selections.

## Game API client and exchange archive

[MugloarClient](src/main/java/dev/mugloar/backend/integration/mugloar/MugloarClient.java) is the Spring client for Start, Messages, Solve, Shop, Buy, and reputation investigation. Give each call a `GameApiSession` with the local session UUID and the play-mode string to record in the archive. Messages and Solve also take the upstream game ID, and Solve takes the snapshot UUID when available and the upstream ad ID. Shop takes the upstream game ID, and Buy also takes the listing exchange UUID and the upstream item ID.

[GameApiResult](src/main/java/dev/mugloar/backend/integration/mugloar/GameApiResult.java) exposes the HTTP status and parsed JSON. Messages exposes the array for either upstream response shape. Start exposes the new upstream game ID in its payload. Both results and [GameApiException](src/main/java/dev/mugloar/backend/integration/mugloar/GameApiException.java) expose the exchange UUID and one-based dispatch order through `exchange()` once the request has been archived. Exceptions also expose the failure kind and HTTP status when available.

[HttpTransport](src/main/java/dev/mugloar/backend/infrastructure/http/HttpTransport.java) sends the HTTP request and reads the response. The client supplies play mode to the archive for use by offline import. `GameSessionService` owns and persists the mode for each session.

| Spring property | Environment variable | Default |
| --- | --- | --- |
| `game.api.base-url` | `GAME_API_BASE_URL` | `https://dragonsofmugloar.com/api/v2` |
| `game.api.connect-timeout` | `GAME_API_CONNECT_TIMEOUT` | `5s` |
| `game.api.read-timeout` | `GAME_API_READ_TIMEOUT` | `15s` |
| `game.api.archive-directory` | `GAME_API_ARCHIVE_DIRECTORY` | `.game-exchanges` relative to the process working directory |

[GameExchangeArchive](src/main/java/dev/mugloar/backend/integration/mugloar/GameExchangeArchive.java) appends to `<sessionId>.ndjson`. The client serializes exchanges within a session and recovers the next order from the archived request records when it restarts. Use one application instance per archive directory. A Start response retains the new game ID in its original body, and subsequent exchanges include it as `gameId`. Each request is followed by a correlated response or transport error when outcome capture succeeds. A request without a complete response has an unknown upstream result. If the body read fails after the headers arrive, the transport-error entry preserves the observed HTTP status and Content-Type, and the exception exposes the status. Set the archive directory to persistent storage when keeping game history across deployments.

Run the focused client, HTTP transport, and archive tests plus the composed capture test with JDK 25. They use mocks, loopback HTTP stubs, and JUnit temporary directories.

```powershell
.\mvnw.cmd "-Dtest=GameApiClientTest,HttpTransportTest,GameExchangeArchiveTest,GameApiCaptureTest" test
```
