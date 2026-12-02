# Spring gameplay and persistence

[Run locally](#run-locally) · [Verify the backend](#verification-on-disposable-postgresql) ·
[Automated play](#automated-play) · [Class map](#class-map) · [Database schema](#database-schema) ·
[Database maintenance](#database-maintenance) · [Exchange archive](#game-api-client-and-exchange-archive)

## Run locally

Use JDK 25 and Docker Compose. From `apps/backend-spring`, start PostgreSQL and Spring.

```powershell
docker compose up -d --wait postgres
.\mvnw.cmd spring-boot:run
```

Spring applies the [Liquibase master changelog](src/main/resources/db/changelog/db.changelog-master.xml) and then Hibernate validates the schema. PostgreSQL listens on loopback. If port 5432 is in use, set `POSTGRES_PORT` for both Compose and Spring.

### IntelliJ application setup

Import `pom.xml` as a Maven project and select JDK 25. Run `dev.mugloar.backend.BackendApplication` with the working directory set to the repository root and VM option `-Duser.timezone=UTC`.

Maven also launches Spring from the repository root so manual and automated sessions share the same `.game-exchanges` directory. Maven sets the UTC option for the application and tests because PostgreSQL JDBC sends the JVM time zone on connection and PostgreSQL can reject legacy host time zone names.

## Verification on disposable PostgreSQL

Run the full Spring suite from `apps/backend-spring` with JDK 25 and Docker running.

```powershell
.\mvnw.cmd clean test
```

Expect 124 passing tests. Testcontainers starts fresh `postgres:17.12` containers, chooses the JDBC ports and credentials, and removes the containers after the run. The tests need no Compose project, fixed port, or database environment variables. A full run fails if Docker is unavailable.

For native IntelliJ JUnit, import or reload the Maven project, then create a **JUnit** run configuration in **Run → Edit Configurations**. Set **Test kind** to **Directory** and select `apps/backend-spring/src/test/java`. Use the `backend-spring` module classpath, JDK 25, and VM options `-Duser.timezone=UTC`. Autoplay verification SQL is loaded from the test classpath. Leave database environment variables unset and run the JUnit configuration.

The [startup suite](src/test/java/dev/mugloar/backend/persistence/LiquibaseChangelogPostgresTest.java) verifies a clean install of 14 Liquibase changesets and upgrades from 12 and 13 changesets. The pre-rename upgrade preserves profile keys and nulls when the session column becomes `profile_version`. The pre-snapshot upgrade populates uncalculated seed rows and preserves local calculations. Each case validates the Hibernate mapping at startup and checks that a restart leaves Liquibase history, including checksums, unchanged.

Each HTTP suite uses a unique schema and starts its own Spring application on an ephemeral loopback port. Gameplay uses a mocked upstream client and verifies committed state independently of HTTP requests. The reputation archive scenario delegates to a real client pointed at a loopback stub.

Run the PostgreSQL HTTP suites with the selector below, or use one class name to run that suite independently.

- [Session and board](src/test/java/dev/mugloar/backend/game/SessionBoardPostgresTest.java)
- [Saved session pagination](src/test/java/dev/mugloar/backend/game/SavedSessionHistoryPostgresTest.java)
- [Solve and history](src/test/java/dev/mugloar/backend/game/SolvePostgresTest.java)
- [Shop catalog](src/test/java/dev/mugloar/backend/game/ShopCatalogPostgresTest.java)
- [Purchase history](src/test/java/dev/mugloar/backend/game/ShopPurchasePostgresTest.java)
- [Reputation and observation history](src/test/java/dev/mugloar/backend/game/ReputationPostgresTest.java)
- [Shared action contention](src/test/java/dev/mugloar/backend/game/GameActionContentionPostgresTest.java)

```powershell
.\mvnw.cmd "-Dtest=SessionBoardPostgresTest,SavedSessionHistoryPostgresTest,SolvePostgresTest,ShopCatalogPostgresTest,ShopPurchasePostgresTest,ReputationPostgresTest,GameActionContentionPostgresTest" test
```

## Automated play

### Automated play HTTP stream

`GET /api/v1/autoplay/profiles` lists profile keys. With Spring and PostgreSQL running, launch a profile and display each line as it arrives.

```powershell
'{"profile":"random-with-healing-v1"}' | curl.exe -N -H "Content-Type: application/json" --data-binary "@-" http://localhost:8080/api/v1/autoplay/runs
```

A valid run returns a UTF-8 plain-text stream with `Cache-Control: no-store`. Read through the terminal `SUMMARY ` line for the final outcome. A competing launch returns a single `RUN_IN_PROGRESS` summary. A response that ends before `SUMMARY ` is incomplete.

The stream uses Spring Boot's MVC application task executor. The MVC async request timeout is disabled by default so a long run can continue while the connection stays open. Individual upstream requests still use the configured game API timeouts. The runner observes a client disconnect when a write or flush fails. It records any still-active session as interrupted under the shared run lease before allowing another launch.

```powershell
.\mvnw.cmd "-Dtest=AutoPlayStreamPostgresTest,AutoPlayPostgresTest,AutoPlayTerminationPostgresTest,AutoPlayCliTest,AutoPlayLineFormatterTest" test
```

### Launch from the CLI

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

The CLI and HTTP launchers share the [profile registry](src/main/java/dev/mugloar/backend/automation/profile/AutoPlayProfileRegistry.java) and [runner](src/main/java/dev/mugloar/backend/automation/AutoPlayRunner.java). Profiles compose rules that propose commands from confirmed state. The runner picks a command and uses the same gameplay services as manual play.

`random-with-shop-v2` can buy from turn 5 and waits at least five confirmed turns after the turn at which it dispatched its last Buy. A valid rejection counts as an attempt. When no offer is affordable, the player continues solving and reconsiders after the next confirmed outcome. Shop offers are reused across purchases.

Launch the healing profile with the same database setup.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=random-with-healing-v1"
```

`random-with-healing-v1` selects random eligible missions and prioritizes an affordable `hpot` at exactly one confirmed life. With unknown offers, it captures the shop at 50 gold or more and then uses the captured price. If the potion is missing, unaffordable, or still waiting for the next confirmed turn, mission play continues. All profiles stop on an unknown mutation outcome.

Launch the estimated reward profile with the same database setup.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=estimated-reward-with-healing-v1"
```

This profile uses the same healing rule and ranks eligible unencoded ads by estimated success probability times the advertised reward. All profiles using the shared mission rule use this calculation. Exact ties are random. When no eligible ad has an estimate, the profile chooses randomly among all eligible ads.

For expected-reward mission selection with healing and equipment upgrades, launch `estimated-reward-with-upgrades-v6`.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=estimated-reward-with-upgrades-v6"
```

Healing has the highest priority and can buy `hpot` at one life. The shared healing rule requires one confirmed turn after the previous potion result, including after a rejection. A successful Solve can make another potion eligible while lives remain at one.

Above 400 gold, the player can buy an affordable `cs` or `wax`. Above 1,200 gold, it prefers an affordable `ch` or `iron` and falls back to the basic pair. The choice within a tier is random. All four upgrades share a five-turn interval measured from the confirmed result of the last upgrade purchase, including a rejection. Potions do not reset this interval. Both rules reuse the current shop snapshot and capture offers when needed.

Launch the data-collection profile to gather outcomes for underrepresented difficulty labels.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=least-sampled-with-healing-v1"
```

This profile uses the same healing rule and favors eligible unencoded ads with the fewest saved attempts for their exact label. It totals successes, failures, and unknown outcomes and treats an unseen nonblank label as having zero attempts. It chooses randomly among tied ads or across all eligible ads when every eligible label is blank or missing. Counts stay fixed during a run. Refresh the catalog between sampling batches to incorporate new outcomes.

### Run output and exit status

After Start commits, the runner loads the saved difficulty catalog once under the run lease and uses it for the rest of the run. An empty catalog allows play. If the read fails, Start is the only upstream call. The CLI exits with status 1 and reports `MISSION_DIFFICULTY_READ_FAILED` with the saved session ID and confirmed Start stats.

The CLI and HTTP stream share the [reporting formatter](src/main/java/dev/mugloar/backend/automation/reporting/AutoPlayLineFormatter.java).

- `START` reports the saved session and profile. `DECISION` shows the selected action and reason before dispatch. `RESULT` shows the confirmed outcome and any error. Action details precede the ` | ` separator and confirmed stats. Displayed reputation uses up to two decimal places.
- Board captures omit stats and reputation. The result uses `ID`, `M`, `R`, and `E` for ad ID, mission preview of up to 10 characters, advertised reward, and saved probability rounded to two decimal places. Ads are separated by ` | `. `E=unknown` covers unavailable estimates and ads that remain encoded.
- The final `SUMMARY ` line includes the saved session ID when available, the stop reason, the final confirmed stats, and the first confirmed turn at or above 1,000 points. Running out of lives or eligible missions exits successfully at any score. An execution failure exits nonzero.

Enable the CLI logger at DEBUG to include the JSON action and summary envelopes with their original precision. The NDJSON archive identifies manual and automated sessions by `playMode`.

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--autoplay --profile=random-with-healing-v1 --logging.level.dev.mugloar.backend.automation.AutoPlayCli=DEBUG"
```

The focused automation suites exercise the profile, the CLI, and the real gameplay workflows with Testcontainers PostgreSQL and a loopback upstream.

```powershell
.\mvnw.cmd "-Dtest=AutoPlayProfileTest,MissionSelectionTest,UpgradePurchaseRuleTest,AutoPlayCliTest,AutoPlayPostgresTest,AutoPlayUpgradesPostgresTest,AutoPlayTerminationPostgresTest,AutoPlayReputationPostgresTest,ReputationPostgresTest" test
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

Run the [read-only PostgreSQL query](src/test/resources/sql/automation/verify-rot13-probe-attempts.sql) to find candidate attempts. In the repository root, open `.game-exchanges/<sessionId>.ndjson` and use the returned Messages and Solve exchange IDs to find the original ad, the actual dispatched path, and the upstream response body. A valid Solve response, including `success: false`, confirms that upstream accepted the ID. An HTTP status alone can be inconclusive. A null `success` means the game outcome is unknown.

## Class map

Package names are relative to `dev.mugloar.backend`. The table shows the main entry points and the workflows they own.

| Package | Responsibility | Main classes |
| --- | --- | --- |
| `dev.mugloar.backend` | Starts the HTTP application or routes a command to its CLI. | [BackendApplication](src/main/java/dev/mugloar/backend/BackendApplication.java) |
| `game` | Manual HTTP entry point for Start, Messages, Solve, Shop, Buy, and reputation investigation. | [GameController](src/main/java/dev/mugloar/backend/game/GameController.java) |
| `game.session` | Starts sessions and serves saved session details and paginated history. | [GameSessionService](src/main/java/dev/mugloar/backend/game/session/GameSessionService.java), [GameSessionController](src/main/java/dev/mugloar/backend/game/session/GameSessionController.java) |
| `game.board` | Captures the current notice board and normalizes encoded ads during capture or backfill. | [BoardService](src/main/java/dev/mugloar/backend/game/board/BoardService.java), [BoardAdBackfillCli](src/main/java/dev/mugloar/backend/game/board/BoardAdBackfillCli.java) |
| `game.solve` | Submits missions against the selected board and serves saved attempts. | [SolveService](src/main/java/dev/mugloar/backend/game/solve/SolveService.java), [SolveHistoryController](src/main/java/dev/mugloar/backend/game/solve/SolveHistoryController.java) |
| `game.shop` | Captures shop offers and selects the current shop snapshot. | [ShopService](src/main/java/dev/mugloar/backend/game/shop/ShopService.java) |
| `game.purchase` | Buys from the selected shop snapshot and serves saved purchase attempts. | [PurchaseService](src/main/java/dev/mugloar/backend/game/purchase/PurchaseService.java), [PurchaseHistoryController](src/main/java/dev/mugloar/backend/game/purchase/PurchaseHistoryController.java) |
| `game.reputation` | Investigates reputation and serves saved observations. | [ReputationService](src/main/java/dev/mugloar/backend/game/reputation/ReputationService.java), [ReputationHistoryController](src/main/java/dev/mugloar/backend/game/reputation/ReputationHistoryController.java) |
| `automation` | Launches and runs automated games. The runner owns pacing, the run lease, and stop conditions. | [AutoPlayController](src/main/java/dev/mugloar/backend/automation/AutoPlayController.java), [AutoPlayCli](src/main/java/dev/mugloar/backend/automation/AutoPlayCli.java), [AutoPlayRunner](src/main/java/dev/mugloar/backend/automation/AutoPlayRunner.java) |
| `automation.profile`, `automation.rules`, `automation.decision` | Compose versioned profiles from reusable rules. Rules propose commands from the same confirmed state. | [AutoPlayProfileRegistry](src/main/java/dev/mugloar/backend/automation/profile/AutoPlayProfileRegistry.java), [DecisionContext](src/main/java/dev/mugloar/backend/automation/decision/DecisionContext.java) |
| `automation.reporting` | Represents decisions, results, and summaries and formats the lines shared by CLI and HTTP. | [AutoPlayLineFormatter](src/main/java/dev/mugloar/backend/automation/reporting/AutoPlayLineFormatter.java) |
| `analytics.difficulty` | Serves saved difficulty estimates and refreshes them from committed Solve attempts. | [MissionDifficultyController](src/main/java/dev/mugloar/backend/analytics/difficulty/MissionDifficultyController.java), [MissionDifficultyCli](src/main/java/dev/mugloar/backend/analytics/difficulty/MissionDifficultyCli.java), [MissionDifficultyService](src/main/java/dev/mugloar/backend/analytics/difficulty/MissionDifficultyService.java) |
| `integration.mugloar` | Sends upstream requests and records exchanges for both play modes. | [MugloarClient](src/main/java/dev/mugloar/backend/integration/mugloar/MugloarClient.java) |

**Manual and automated play share the same gameplay services.** `GameController` calls them for manual requests. The CLI and HTTP autoplay entry points use the same `AutoPlayRunner`, which calls those services for the actions its profile selects. Both modes use the same workflow transactions, snapshot and attempt persistence, Mugloar client, and NDJSON archive. A new profile changes how actions are chosen by composing rules. The gameplay and recording paths stay shared.

## Database schema

The diagram shows the application tables, selected columns, and the planned mission type catalog. Links show the foreign keys that connect saved gameplay records, including the planned classification link.

```mermaid
erDiagram
    game_session ||..o{ board_snapshot : captures
    board_snapshot ||..o{ board_ad : contains
    board_ad ||..o{ solve_attempt : selected_for
    "mission_type (planned)" |o..o{ board_ad : classifies
    game_session ||..o{ shop_snapshot : captures
    shop_snapshot ||..o{ shop_offer : contains
    shop_item ||..o{ shop_offer : listed_as
    shop_offer ||..o{ purchase_attempt : selected_for
    game_session ||..o{ reputation_observation : records

    game_session {
        uuid id PK
        text game_id
        text profile_version
        uuid start_exchange_id
        uuid current_board_id FK
        uuid current_shop_id FK
    }
    board_snapshot {
        uuid id PK
        uuid session_id FK
        uuid exchange_id
        bigint exchange_order
    }
    board_ad {
        uuid id PK
        uuid snapshot_id FK
        text ad_id
        text difficulty_label
        boolean encoding_normalized
    }
    solve_attempt {
        uuid id PK
        uuid board_ad_id FK
        uuid exchange_id
        bigint exchange_order
        boolean success
    }
    shop_snapshot {
        uuid id PK
        uuid session_id FK
        bigint exchange_order
    }
    shop_item {
        text id PK
        text description
    }
    shop_offer {
        uuid id PK
        uuid snapshot_id FK
        uuid session_id FK
        text item_id FK
        integer cost
    }
    purchase_attempt {
        uuid id PK
        uuid offer_id FK
        uuid session_id FK
        text item_id FK
        uuid exchange_id
        bigint exchange_order
        boolean shopping_success
    }
    reputation_observation {
        uuid id PK
        uuid session_id FK
        bigint exchange_order
        numeric people
        numeric state
        numeric underworld
    }
    mission_difficulty {
        text label PK
        bigint success_count
        bigint failure_count
        bigint unknown_count
        numeric estimated_probability
        timestamptz calculated_at
    }
```

- A session can point to its current board and shop through the nullable `current_board_id` and `current_shop_id` foreign keys. Historical snapshots remain linked through their `session_id`. Each Solve links to the exact saved ad and each Buy to the exact saved offer, including its price.
- `mission_difficulty` stores aggregates by label. The refresh joins Solve attempts to their saved ads and groups by `difficulty_label`. There is no foreign key from an ad label to the catalog, so a new label can be captured before a refresh.
- **Planned.** `mission_type` will classify ads by their message patterns. An ad can reference one type or remain unclassified. This would let analytics compare Solve outcomes by mission type as well as by advertised difficulty. See [S4-06 in the plan](../../PLAN.md#stage-4--automated-play-ui-and-session-history).
- Raw exchanges are kept in [per-session NDJSON files](#game-api-client-and-exchange-archive). The Start reference and exchange IDs correlate database records with those files. For Shop snapshots and reputation observations, the row's primary key is also its archive exchange ID.

See the [Liquibase master changelog](src/main/resources/db/changelog/db.changelog-master.xml) for the full schema and composite foreign keys.

## Manual gameplay API and service

[GameController](src/main/java/dev/mugloar/backend/game/GameController.java) serves the gameplay routes in the [gameplay HTTP API](../../DOMAIN.md#gameplay-http-contract) under `/api/v1/games`. Session and snapshot IDs use [canonical UUID syntax](src/main/java/dev/mugloar/backend/infrastructure/http/binding/CanonicalUuidParser.java). [GameRequestIds](src/main/java/dev/mugloar/backend/game/http/GameRequestIds.java) translates malformed IDs for the gameplay and saved-read controllers. Malformed IDs return `400 INVALID_REQUEST` and unknown session UUIDs return `404 SESSION_NOT_FOUND`. Ad IDs are opaque strings. An explicit board fetch can still dispatch when an active session has zero lives.

[GameSessionService](src/main/java/dev/mugloar/backend/game/session/GameSessionService.java) starts manual games and reads saved state for [GameSessionController](src/main/java/dev/mugloar/backend/game/session/GameSessionController.java). [BoardService](src/main/java/dev/mugloar/backend/game/board/BoardService.java) captures and selects notice boards. [SolveService](src/main/java/dev/mugloar/backend/game/solve/SolveService.java) submits solves and reads saved attempts in archive dispatch order for [SolveHistoryController](src/main/java/dev/mugloar/backend/game/solve/SolveHistoryController.java).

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

[ShopService](src/main/java/dev/mugloar/backend/game/shop/ShopService.java) captures and selects shop snapshots. [PurchaseService](src/main/java/dev/mugloar/backend/game/purchase/PurchaseService.java) dispatches Buy against the selected shop offer and reads saved purchases for [PurchaseHistoryController](src/main/java/dev/mugloar/backend/game/purchase/PurchaseHistoryController.java). The [shop and reputation HTTP contract](../../DOMAIN.md#shop-and-reputation-http-contract) defines the routes and response examples. Shop IDs match the listing's archive exchange UUID. Each attempt links to the selected offer, which retains its observed name and price.

A dispatched Buy clears the current board and keeps the current shop snapshot on success, rejection, and unknown outcome. The attempt and any returned stat changes commit together. A pre-dispatch rejection keeps both snapshots. A successful Shop capture replaces the current snapshot, and a failed capture preserves it. A Buy using a replaced snapshot returns `409 STALE_SELECTION` before dispatch and creates no attempt. A dispatched Solve also clears the board and keeps the current shop available while the session remains eligible. The PostgreSQL HTTP suite includes the Shop and Buy workflows.

## Reputation and saved observations

[ReputationService](src/main/java/dev/mugloar/backend/game/reputation/ReputationService.java) captures one archived observation per valid investigation. [ReputationHistoryController](src/main/java/dev/mugloar/backend/game/reputation/ReputationHistoryController.java) returns saved observations in dispatch order. Investigation preserves the saved session and both snapshot selections.

## Database maintenance

### Encoded board ad backfill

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

### Mission difficulty catalog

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
