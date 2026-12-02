# Spring gameplay and persistence

Use JDK 25 and Docker Compose. Run these commands from `apps/backend-spring`.

```powershell
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run
```

In IntelliJ, import `pom.xml` as a Maven project, select JDK 25, set the application run configuration working directory to the repository root, and run `dev.mugloar.backend.BackendApplication` with the VM option `-Duser.timezone=UTC`. Maven also runs the application from the repository root so manual play and the CLI share the same archive directory. Maven sets the same VM option for the application and tests because PostgreSQL JDBC sends the JVM time zone during connection startup and the container can reject legacy host time zone names. PostgreSQL listens on loopback. Set `POSTGRES_PORT` for both Compose and Spring if port 5432 is in use. Spring applies the [Liquibase master changelog](src/main/resources/db/changelog/db.changelog-master.xml) and then Hibernate validates the mapping. Spring initializes session, board, solve, and shop persistence at startup.

## Verification on disposable PostgreSQL

Run the full Spring suite from `apps/backend-spring` with JDK 25 and Docker running.

```powershell
.\mvnw.cmd clean test
```

Expect 116 passing tests. Testcontainers starts fresh `postgres:17.12` containers, chooses the JDBC ports and credentials, and removes the containers after the run. The tests need no Compose project, fixed port, or database environment variables. A full run fails if Docker is unavailable.

For native IntelliJ JUnit, import or reload the Maven project, then create a **JUnit** run configuration in **Run → Edit Configurations**. Set **Test kind** to **Directory** and select `apps/backend-spring/src/test/java`. Use the `backend-spring` module classpath, JDK 25, and VM options `-Duser.timezone=UTC`. Set the working directory to `apps/backend-spring` so the autoplay suite can read the verification SQL. Leave database environment variables unset and run the JUnit configuration.

The [startup suite](src/test/java/dev/mugloar/backend/persistence/LiquibaseChangelogPostgresTest.java) verifies a clean install of 14 Liquibase changesets and upgrades from 12 and 13 changesets. The pre-rename upgrade preserves profile keys and nulls when the session column becomes `profile_version`. The pre-snapshot upgrade populates uncalculated seed rows and preserves local calculations. Each case validates the Hibernate mapping at startup and checks that a restart leaves Liquibase history, including checksums, unchanged.

Each HTTP suite uses a unique schema and starts its own Spring application on an ephemeral loopback port. Gameplay uses a mocked upstream client and verifies committed state independently of HTTP requests. The reputation archive scenario delegates to a real client pointed at a loopback stub.

Run the PostgreSQL HTTP suites with the selector below, or use one class name to run that suite independently.

- [Session and board](src/test/java/dev/mugloar/backend/game/SessionBoardPostgresTest.java)
- [Saved session pagination](src/test/java/dev/mugloar/backend/game/SavedSessionHistoryPostgresTest.java)
- [Solve and history](src/test/java/dev/mugloar/backend/game/SolvePostgresTest.java)
- [Shop and purchase history](src/test/java/dev/mugloar/backend/game/ShopPurchasePostgresTest.java)
- [Reputation and observation history](src/test/java/dev/mugloar/backend/game/ReputationPostgresTest.java)
- [Shared action contention](src/test/java/dev/mugloar/backend/game/GameActionContentionPostgresTest.java)

```powershell
.\mvnw.cmd "-Dtest=SessionBoardPostgresTest,SavedSessionHistoryPostgresTest,SolvePostgresTest,ShopPurchasePostgresTest,ReputationPostgresTest,GameActionContentionPostgresTest" test
```

## Encoded board ad backfill

Run the disposable PostgreSQL verification before scheduling backfill on the intended database. These suites test the archived Base64 and ROT13 fixtures, committed updates, skip reports, rerun safety, and rollback on a forced database write failure.

```powershell
.\mvnw.cmd "-Dtest=BoardAdDecoderTest,BoardAdBackfillPostgresTest,LiquibaseChangelogPostgresTest" test
```

For maintenance, stop gameplay and imports, confirm Spring is pointed at the intended PostgreSQL database, and run the [backfill command](src/main/java/dev/mugloar/backend/game/board/BoardAdBackfillCli.java) from `apps/backend-spring` with that database running.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--normalize-encoded-board-ads"
```

The command runs in a non-web context and reports counts after commit. Malformed, unsupported, or colliding encoded rows retain their stored fields. Each skip reports the local ad, session, and snapshot UUIDs, the Messages exchange UUID, and the reason. A write failure exits nonzero and rolls back the backfill. Run this command separately from autoplay, profile listing, and difficulty refresh.

The saved local ad UUID and its Solve attempt links are retained. Solve History displays the updated ad ID and message, and the NDJSON archive retains the upstream response. Reload any board opened before maintenance after restarting gameplay. Run the difficulty refresh separately after the backfill commits.

## Mission difficulty catalog

On startup, Liquibase fills uncalculated seed rows with a bundled snapshot from project runs and preserves any existing calculations. The server exposes the saved catalog at `GET /api/v1/analytics/mission-difficulties` under the [mission difficulty HTTP contract](../../DOMAIN.md#mission-difficulty-http-contract). The GET reads the latest committed calculation.

With PostgreSQL running, use `--refresh-mission-difficulty` to recompute the catalog from local committed Solve attempts. This can replace the bundled estimates.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--refresh-mission-difficulty"
```

Refresh discovers nonblank labels on plain and successfully normalized ads, including labels with no attempts. Each outcome is attributed through the exact saved ad UUID and grouped by its stored label. Ads that remain encoded are excluded from discovery and counting. The estimate uses successes and failures, with unknown outcomes reported as a separate count.

The command runs in a non-web context and reports the number of labels after the refresh commits. A failure exits nonzero. Run it separately from autoplay.

Run the focused refresh, HTTP, and migration restart checks from the same directory.

```powershell
.\mvnw.cmd "-Dtest=MissionDifficultyPostgresTest,LiquibaseChangelogPostgresTest" test
```

## Automated play

List the available profiles from `apps/backend-spring`. Listing needs no database or upstream connection.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--list-autoplay-profiles"
```

Start the local database and launch a fresh automated game using the configured upstream game API.

```powershell
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=random-with-shop-v2"
```

The CLI uses a non-web Spring context. One automated run can hold the database-wide lease at a time. The default pause is 200 ms between upstream actions. Append `--autoplay-delay-ms=<milliseconds>` inside the Maven application arguments to configure it.

`random-with-shop-v2` can buy from turn 5 and waits at least five confirmed turns after the turn at which it dispatched its last Buy. A valid rejection counts as an attempt. When no offer is affordable, the player continues solving and reconsiders after the next confirmed outcome. Shop offers are reused across purchases.

Launch the healing profile with the same database setup.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=random-with-healing-v1"
```

`random-with-healing-v1` selects random eligible missions and prioritizes an affordable `hpot` at exactly one confirmed life. With unknown offers, it captures the shop at 50 gold or more and then uses the captured price. If the potion is missing or unaffordable, mission play continues. A confirmed rejection suppresses further healing purchases until the confirmed life count changes. All profiles stop on an unknown mutation outcome.

Launch the estimated reward profile with the same database setup.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=estimated-reward-with-healing-v1"
```

This profile uses the same healing rule and ranks eligible unencoded ads by estimated probability times advertised reward. Exact ties are random. When no eligible ad has an estimate, the profile chooses randomly among all eligible ads.

Launch the data-collection profile to gather outcomes for underrepresented difficulty labels.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=least-sampled-with-healing-v1"
```

This profile uses the same healing rule and favors eligible unencoded ads with the fewest saved attempts for their exact label. It totals successes, failures, and unknown outcomes and treats an unseen nonblank label as having zero attempts. It chooses randomly among tied ads or across all eligible ads when every eligible label is blank or missing. Counts stay fixed during a run. Refresh the catalog between sampling batches to incorporate new outcomes.

For every profile, the runner reads the saved difficulty catalog once under the run lease after Start commits and before the first decision. An empty catalog allows play. A failed Start skips the read. If the read fails, the CLI exits with status 1 and reports `MISSION_DIFFICULTY_READ_FAILED`, the saved session ID, and the confirmed Start stats in the usual summary. Start is the only upstream call in that case.

The CLI logs a saved `START`, each winning `DECISION` before dispatch, and each confirmed `RESULT` at INFO. The session ID appears on `START` and `SUMMARY`. Board lines omit stats and reputation. A board result uses `ID`, `M`, `R`, and `E` for the ad ID, a mission preview of at most 10 characters, advertised reward, and saved probability rounded to two decimal places. Ads are separated by ` | `. `E=unknown` covers unavailable estimates and ads that remain encoded. The final autoplay message begins with `SUMMARY ` and contains the saved session ID when available, the stop reason, final confirmed stats, and the first confirmed turn at or above 1,000 points. Running out of lives or eligible missions exits successfully, including below 1,000. An execution failure exits nonzero. The Maven and IntelliJ launch instructions use the root `.game-exchanges` directory for both manual and automated sessions. The NDJSON `playMode` field identifies the mode.

Action lines show details before ` | ` and the confirmed stats. `DECISION` includes the reason, and `RESULT` includes the outcome and any error. Displayed reputation uses up to two decimal places. Enable the CLI logger at DEBUG to include the legacy JSON action and summary envelopes with the original precision.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=random-with-healing-v1 --logging.level.dev.mugloar.backend.automation.AutoPlayCli=DEBUG"
```

The focused automation suites exercise the profile, the CLI, and the real gameplay workflows with Testcontainers PostgreSQL and a loopback upstream.

```powershell
.\mvnw.cmd "-Dtest=AutoPlayProfileTest,AutoPlayCliTest,AutoPlayPostgresTest,ReputationPostgresTest" test
```

### Automated play HTTP stream

`GET /api/v1/autoplay/profiles` lists profile keys. With Spring and PostgreSQL running, launch a profile and display each line as it arrives.

```powershell
'{"profile":"random-with-healing-v1"}' | curl.exe -N -H "Content-Type: application/json" --data-binary "@-" http://localhost:8080/api/v1/autoplay/runs
```

A valid run returns a UTF-8 plain-text stream with `Cache-Control: no-store`. Read through the terminal `SUMMARY ` line for the final outcome. A competing launch returns a single `RUN_IN_PROGRESS` summary. A response that ends before `SUMMARY ` is incomplete.

The stream uses Spring Boot's MVC application task executor. The MVC async request timeout is disabled by default so a long run can continue while the connection stays open. Individual upstream requests still use the configured game API timeouts. The runner observes a client disconnect when a write or flush fails. It records any still-active session as interrupted under the shared run lease before allowing another launch.

```powershell
.\mvnw.cmd "-Dtest=AutoPlayStreamPostgresTest,AutoPlayPostgresTest,AutoPlayCliTest,AutoPlayLineFormatterTest" test
```

### Automated reputation

Both opt-in profiles use estimated-reward missions and healing. When a measurement is due and lives remain, investigation takes priority.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=reputation-after-solve-v1"
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=reputation-after-solve-5-turn-min-v1"
```

The first profile measures immediately after each successful Solve while lives remain. In the five-turn profile, a successful Solve opens a pending measurement. The first threshold is confirmed turn five. Later thresholds are five turns beyond the preceding observation's saved turn. Buy and unsuccessful Solve can reach the threshold while a measurement is pending. A successful investigation consumes the pending measurement, leaves confirmed stats and selections intact, and updates the latest observation in runner events. A failed investigation ends the run with `ACTION_FAILED` and exit status 1.

### ROT13 probe

Launch the opt-in profile with the same database setup.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=rot13-probe-with-healing-v1"
```

Healing takes priority. The profile otherwise tries the first successfully normalized ROT13 ad on the current board and falls back to random unencoded missions while waiting for one.

Run the [read-only PostgreSQL query](sql/verify-rot13-probe-attempts.sql) to find candidate attempts. In the repository root, open `.game-exchanges/<sessionId>.ndjson` and use the returned Messages and Solve exchange IDs to find the original ad, the actual dispatched path, and the upstream response body. A valid Solve response, including `success: false`, confirms that upstream accepted the ID. An HTTP status alone can be inconclusive. A null `success` means the game outcome is unknown.

## Manual gameplay API and service

[GameController](src/main/java/dev/mugloar/backend/game/GameController.java) serves the gameplay routes in the [Stage 1 HTTP API](../../DOMAIN.md#stage-1-http-contract) under `/api/v1/games`. Session and snapshot IDs use [canonical UUID syntax](src/main/java/dev/mugloar/backend/infrastructure/http/binding/CanonicalUuidParser.java). [GameRequestIds](src/main/java/dev/mugloar/backend/game/http/GameRequestIds.java) translates malformed IDs for the gameplay and saved-read controllers. Malformed IDs return `400 INVALID_REQUEST` and unknown session UUIDs return `404 SESSION_NOT_FOUND`. Ad IDs are opaque strings. An explicit board fetch can still dispatch when an active session has zero lives.

[GameSessionService](src/main/java/dev/mugloar/backend/game/session/GameSessionService.java) starts manual games and restores saved state through [GameSessionController](src/main/java/dev/mugloar/backend/game/session/GameSessionController.java). [BoardService](src/main/java/dev/mugloar/backend/game/board/BoardService.java) captures and selects notice boards. [SolveService](src/main/java/dev/mugloar/backend/game/solve/SolveService.java) submits solves and reads saved attempts in archive dispatch order for [SolveHistoryController](src/main/java/dev/mugloar/backend/game/solve/SolveHistoryController.java). Session and history reads use read-only transactions against PostgreSQL.

Board capture and solve both lock the session row through commit. Buy, Solve, and reputation investigation use [GameSessionLocks](src/main/java/dev/mugloar/backend/game/session/GameSessionLocks.java) to acquire a transaction-scoped PostgreSQL advisory lock before the session row lock. A competing Solve gets `SOLVE_IN_PROGRESS` and a competing Buy gets `ACTION_IN_PROGRESS` before dispatch. Each dispatched solve saves its attempt, clears the current board, and applies any session changes together. Recorded upstream errors commit before the service returns the error with its attempt ID. The exchange archive is written outside the database transaction. If the database commit fails after dispatch, the archive retains the exchange for future recovery.

The current-board changeset adds a nullable reference on `game_session`. Capturing a board sets it, including for an empty board. A dispatched solve clears it, including when the outcome is unknown. Existing sessions start with an unset reference and need a fresh board before solving. Historical snapshots stay available for attempt history.

`BoardService.captureBoard` is the only service operation that calls Messages. A new snapshot uses the Messages exchange UUID as its local ID. The Solve archive entry uses that Messages exchange UUID as its `snapshotId`, including when the selected snapshot has an older, distinct local ID.

Board capture applies the same normalization and snapshot collision rules as backfill. The board response gives the decoded ID, message and probability for successfully normalized ads. Each message includes the original JSON `encrypted` marker, with an explicit null for absent and null markers. Use the ID from the selected board for manual Solve. Unrecognized markers, malformed encodings and collisions leave the raw fields available. The [capture and Solve test](src/test/java/dev/mugloar/backend/game/board/BoardCaptureNormalizationPostgresTest.java) uses loopback upstream responses and checks the requests, archive, and committed rows.

An `HTTP_STATUS` solve failure with status 404 interrupts the session with `UPSTREAM_NOT_FOUND`. Transport and outcome archive failures keep the session active and record `UPSTREAM_ERROR` with the observed status, including 404. A request archive failure leaves the current board available because the client stops before dispatch.

The [session](src/test/java/dev/mugloar/backend/game/session/GameSessionServiceTest.java), [board](src/test/java/dev/mugloar/backend/game/board/BoardServiceTest.java), and [Solve](src/test/java/dev/mugloar/backend/game/solve/SolveServiceTest.java) unit tests use mocks and run without Docker.

```powershell
.\mvnw.cmd "-Dtest=GameSessionServiceTest,BoardServiceTest,SolveServiceTest" test
```

## Saved session history

`GET /api/v1/games?page=0&size=20` reads one row per saved session and includes its latest successful reputation observation by exchange order, or null. The default page is 0 and the default size is 20. Sizes range from 1 through 100, and `page × size` must be at most 2147483647. Order is descending by last confirmed response time with nulls last, then descending by session UUID. A valid page beyond the available rows returns empty items and the actual totals. See the [saved sessions contract](../../DOMAIN.md#list-saved-sessions) for fields and validation.

## Shop and purchase history

[ShopService](src/main/java/dev/mugloar/backend/game/shop/ShopService.java) captures and selects shop snapshots. [PurchaseService](src/main/java/dev/mugloar/backend/game/purchase/PurchaseService.java) dispatches Buy against the selected shop offer and reads saved purchases for [PurchaseHistoryController](src/main/java/dev/mugloar/backend/game/purchase/PurchaseHistoryController.java). The [Stage 2 HTTP contract](../../DOMAIN.md#stage-2-http-contract-for-review) defines the routes and response examples. Shop IDs match the listing's archive exchange UUID. Each attempt links to the selected offer, which retains its observed name and price.

A dispatched Buy clears the current board and keeps the current shop snapshot on success, rejection, and unknown outcome. The attempt and any returned stat changes commit together. A pre-dispatch rejection keeps both snapshots. A successful Shop capture replaces the current snapshot, and a failed capture preserves it. A Buy using a replaced snapshot returns `409 STALE_SELECTION` before dispatch and creates no attempt. A dispatched Solve also clears the board and keeps the current shop available while the session remains eligible. The PostgreSQL HTTP suite includes the Shop and Buy workflows.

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
