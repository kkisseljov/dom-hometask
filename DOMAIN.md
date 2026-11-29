# Domain and Acceptance Criteria

## Requirements and decisions

| ID | Rule or question | Status | Source or rationale |
| --- | --- | --- | --- |
| R1 | A player can start a game, view ads, choose an ad to solve, and buy shop items. The app displays score, gold, and lives. It must be possible to reach 1,000 points. | Required | Visual Adventure assignment |
| R2 | A program starts a game, chooses and solves ads until lives run out, and reliably reaches 1,000 points. Purchases are optional. | Required | Scripting Adventure assignment |
| R3 | The web app is responsive, works across browsers, and implements state management. | Required | Fullstack task overview |
| R4 | The solution handles errors, validates inputs, and includes unit tests. | Required | Fullstack task overview |
| D1 | The first slice supports manual gameplay and saved solve history in Vue, with upstream exchange capture in Spring. | Agreed | Stage 1 scope |
| D2 | Build an analysis dataset with one row per solve attempt, shared by manual play and automated runs. Use it to explore associations between conditions at the time of selection and game outcomes. | Proposed | Game analytics |
| D3 | Use a Spring service to own game operations and persist observations. Vue calls that service. Manual play and the future automated player share the same game operations. | Proposed | Fullstack design |
| D4 | Use PostgreSQL for game history and analytics. Prototype an NDJSON archive for offline reconstruction of captured observations. | Agreed | Storage and recovery review |
| D5 | Use Liquibase for versioned PostgreSQL schema migrations. | Agreed | [Liquibase changelog conventions](apps/backend-spring/AGENTS.md#liquibase-changelogs) |
| D6 | Build Spring with Maven, run PostgreSQL in Docker Compose, and apply Liquibase migrations on application startup. | Agreed | Local development review |
| D7 | Use Java 25 LTS for the Spring application. The local IDE uses OpenJDK 25.0.1. | Agreed | Runtime selection |
| D8 | Use Spring Data JPA for gameplay entity persistence and ordinary reads. Use SQL for analytical aggregations and calculations. | Agreed | Backend persistence review |
| D9 | Build the new applications in `apps/backend-spring` and `apps/frontend-vue`. | Agreed | Application layout review |

## Stage 1 — Manual game with saved history

The player starts a game, fetches the board, selects an ad, and sees the result and saved history. See the [Stage 1 HTTP contract](#stage-1-http-contract) for the observable behavior and [PLAN.md](PLAN.md) for verification and upcoming work.

### Gameplay rules

- An accepted solve with `success: false` still updates the session from the response. Record zero lives and the score as observed. Defer the automatic completion transition pending the [zero-lives experiment](#zero-lives-experiment).
- A stale local selection gives the player a way to refresh the board. On an upstream solve failure classified as `HTTP_STATUS` with status 404, close the local session with reason `UPSTREAM_NOT_FOUND`, retain the last known stats, and record the HTTP failure with unknown game outcome. Offer a new game. A body-read or archive failure remains `UPSTREAM_ERROR` even when its observed status is 404.
- Reject overlapping solves for the same session and verify that the selected ad belongs to the current snapshot before dispatch. For other upstream failures, preserve the last known stats, record and show the error, and avoid automatic mutation retries.
- Persist the original board and upstream result, or the failure details when available. Retain enough context to distinguish an ad reward from the actual score change. Support a recorded score of at least 1,000 independently of session completion.

### Backend boundaries

The `game` package owns gameplay operations and their history. Put `GameController` and `GameService` at its entry point, upstream game API code and its archive in `game.api`, and persisted game observations in `game.history`. Place domain-independent HTTP transport under `infrastructure.http`. The transport has no dependency on gameplay or archive types.

Start with one `GameController` for the Stage 1 endpoints and one `GameService` for gameplay orchestration, alongside the upstream client and JPA repositories. Organize new controllers around coherent resource boundaries when analytics or automated runs expose their own workflows. Keep Liquibase in charge of schema changes. Consider JPA specifications when collection endpoints need composable filters, sorting, and pagination. Introduce a shared specification builder when actual endpoints demonstrate a recurring pattern.

Revisit a `GameSessionService` when preparing the shop slice. If buying repeats the session lookup, locking, and playability checks used by solving, raise the extraction in Spring review. Consider a separate task if it simplifies multiple workflows while keeping transaction ownership clear. Document any extracted method's locking and transaction expectations in Javadoc.

When adding past-game browsing, consider moving the session history read into a dedicated controller. The same `GET /api/v1/games/{sessionId}/history` route can show attempts for a current or past game. Keep the route stable if only controller ownership changes. Use separate aggregation queries when analytics needs comparisons across games.

### Vue organization

- The application layout and router live in `app`. Each page owns a folder under `app/pages`. The game page owns the route and coordinates the game components. The layout renders navigation for implemented pages. Analytics and automated runs can add pages as their workflows take shape.
- Organize `features` around product capabilities that align with backend controllers where practical. `features/game` owns the gameplay HTTP client, session state, and components such as the score panel, notice board, and history. Keep reusable product-independent components in `core`.
- Use `/games/:sessionId` for the active game route. The route ID selects the session. Spring owns persisted game state, and Vue owns the current view, pending requests, and user-facing errors.
- Review visual design after the game page has representative loaded, empty, and error states.

### Zero-lives experiment

Use a disposable game played manually. Save the solve response that first reports zero lives, then capture responses from `messages`, `shop`, and `investigate/reputation` with the same upstream game ID. Save the request order, timestamps, HTTP status, and original body, including error bodies. Capture the first checks promptly so elapsed time can be considered when interpreting 404s. Carry out any follow-up solve or purchase as a separate manual check after those responses are captured.

The standard Vue flow stops offering solves at zero lives and allows a new game with a new local session ID. Keep the local session `ACTIVE` after an observed zero-lives result, including when a subsequent board fetch reports upstream game over. Retain the zero-lives response and last known score and keep the session available for local history reads.

Once the shop listing and reputation investigation are implemented, repeat those calls manually through Spring on disposable sessions at zero lives and after an idle interval. Record elapsed time and the actual response for each operation in the exchange archive. Treat a timeout as a hypothesis until the evidence distinguishes it from an unavailable ad or game. Review the captured results before deciding when to transition to `COMPLETED` and which client actions to gate.

## Proposed analytics data

### Storage and recovery proposal

Use PostgreSQL for game state and analytics. Start with sessions, notice board snapshots with their ads, and solve attempts. Link each attempt to the chosen ad in the exact snapshot shown to the player. Store frequently queried values in typed columns, including score, gold, lives, turn, reward, difficulty label, and the nullable game outcome. Keep parsed upstream JSON in `jsonb` where useful for extracting additional fields later. Start with a SQL view that joins the observations into one row per attempt. Add precomputed aggregates if measured query latency warrants them.

#### Proposed logical schema

| Table | Grain and key data |
| --- | --- |
| `game_session` | One local session. Stores the local ID, upstream game ID when assigned, play mode, strategy version when applicable, last known game stats, and completion status. |
| `board_snapshot` | One successful notice board fetch within a session, including an empty board. Stores the fetch time, last known turn at capture, and archive exchange ID. |
| `board_ad` | One ad within a board snapshot. Keyed by snapshot and external ad ID. Stores message, numeric reward, expiration in turns, difficulty label, and any extra JSON fields. |
| `solve_attempt` | One dispatched solve, linked to the selected board ad. Stores the exchange ID and order, before and after game stats, request outcome, and nullable game success. |
| `shop_snapshot` | One successful shop fetch within a session. Stores the fetch time, last known turn at capture, and archive exchange ID. |
| `shop_offer` | One item within a shop snapshot. Keyed by snapshot and external item ID. Stores name and price as offered. |
| `purchase_attempt` | One dispatched purchase, linked to the selected shop offer. Stores the exchange ID and order, purchase result, and before and after gold, lives, level, and turn when observed. |

Snapshots belong to one session. A solve or purchase must reference an offer from that same session. A later snapshot may contain the same external ad or item ID with different observed values. Keep the old observations so historical attempts retain their original terms. Repeated purchases of the same item are separate attempts. Request failures can leave the result and after values unknown. A game-level failure with a valid response retains the returned stats.

The local session ID identifies each game record. Treat the upstream game ID as opaque and allow it to repeat.

For analyses of later solves, compare the order of attempts within the same session and use purchases with observed success before the solve. Keep a single row per solve in the analysis view, using aggregates or filters over purchase history so multiple purchases cannot duplicate a solve. Stage 1 implements sessions, board snapshots, ads and solves. Add shop tables with the shop slice.

Stage 1 uses application-assigned UUIDs for local records so their identifiers can be reused during archive import. A board ad has a local primary key and a unique pair of snapshot ID and upstream ad ID. A solve derives its session through the selected ad and snapshot. An unknown game outcome leaves success nullable independently of the request error code and HTTP status.

The start exchange ID is optional. Board snapshots and solve attempts require a stable exchange ID, unique within each table. A solve stores the archive exchange order. The archive slice still needs to settle how to allocate that order across operations in a session. The upstream game ID is stored as optional text. Confirm its uniqueness scope before relying on it as an independent lookup key.

#### Exchange archive

Capture upstream HTTP exchanges at the Spring game API client in a dedicated append-only NDJSON archive, separate from diagnostic logs. Use one file per local session ID, allocated before calling game start, and record the upstream game ID when it becomes known. Give every exchange a stable ID and record its order, timestamps, operation, method and path, request body when present, HTTP status, content type, original response body as text, or transport failure. Include the snapshot identifier for a solve when available. Omit credentials from the archive.

`GameService` owns play mode, persists it with the game session, and supplies it as archive metadata. Retain `playMode` in the NDJSON so offline import can restore the original session mode without a guessed default. The HTTP transport receives only HTTP inputs.

Use the archived Messages exchange ID as the local ID for newly captured board snapshots. Keep existing local snapshot IDs in the gameplay API. The `snapshotId` in an archived Solve identifies the originating Messages exchange, including when a legacy snapshot has a different local ID.

Assign the exchange order within the local session before dispatch. The response or error retains the request's order, including failed exchanges. Offline import preserves the archived order.

When reading the response body fails after HTTP headers arrive, retain the observed HTTP status and content type in the transport-error record. The game outcome remains unknown. Local development uses `.game-exchanges/<sessionId>.ndjson` relative to the Spring process working directory. Set the working directory to `apps/backend-spring` in IntelliJ or configure an explicit archive directory.

Capture the request before dispatch and append the matching response or transport error before parsing it or updating the database. An exchange without a recorded outcome remains unknown. Keep the archive on persistent storage and copy it off the application host if recovery from host loss is needed. Verify recoverability by importing captured exchanges into an empty database using the stable IDs, then importing again and checking that history and counts stay the same. Import reads the archive locally and makes no upstream calls.

### Observations to retain

#### Manual upstream observations

- In the November 28 captures beginning `3401` and `aeca`, consecutive successful Messages responses retained unspent ads by `adId`. Removed ads had either been submitted to Solve or had one turn remaining in the preceding snapshot. In `aeca`, the board remained unchanged after a rejected Solve with HTTP 400. These are observations from two games.
- Across 21 adjacent board comparisons in `aeca76fc`, 20 removed ads had a Solve response with HTTP 200 and the other 15 had `expiresIn: 1` on the preceding board. The difficulty label stayed the same for every retained ad in this capture.
- The `aeca76fc` capture contains five distinct ads with `encrypted: 1`. Base64 decoding produced readable `adId`, `message`, and `probability` values. Exchange 41 sent the encoded ID and received HTTP 400. The board at exchange 42 matched exchange 40, including the expiration counts. Rewards and expiration arrived as numbers. Verification of the accepted ID format and support for encoded ads are deferred to a later slice.
- Both completed captures returned HTTP 410 with `{"status":"Game Over"}` from Messages shortly after a Solve reported zero lives. In `aeca76fc`, exchanges 45 and 46 show these responses about 2.5 seconds apart. The same Messages request in `3401` returned HTTP 404 about 23 minutes later. In `d2`, Start succeeded and the first Messages request returned HTTP 404 about 64 minutes later.

| Data | Examples |
| --- | --- |
| Session status | Last known score, lives, and turn, last successful response time, and observed completion time and reason when available |
| Attempt context | Game ID, turn, manual or automated mode, strategy version |
| Available ads and the chosen ad | Notice board snapshot, ad ID, message, derived task type, advertised reward, difficulty label, turns until expiration |
| State before the attempt | Lives, gold, score, dragon level, latest observed reputation and the turn when it was measured |
| Shop history before the attempt | Item IDs and costs, purchase result, purchase turn, changes in gold, lives and dragon level |
| Outcome | Success, changes in score, gold and lives, reputation change when measured around the attempt |

Use typed fields for grouping and calculations. Keep missing observations nullable so a missing reputation measurement stays distinct from a measured zero. Retain skipped ads with the notice board snapshot so selection can be analyzed. Success rates use attempts with observed outcomes as their denominator.

Retain the observed zero-lives result separately from the lifecycle transition under review. An upstream solve 404 without a recorded zero-lives result closes the session locally as interrupted with an unknown final game outcome. Record a solve request's HTTP status separately from session status. Track reaching 1,000 points separately from completion so a session can meet the score target while play continues.

## Proposed analytics views

- Compare success rates by difficulty label and task type with counts and uncertainty intervals. Allow filtering by dragon level and play mode.
- Compare advertised rewards across task types. Chart reputation changes by task type when before and after measurements are available.
- Inspect immediate changes after each purchase and compare later solve outcomes by purchased item, difficulty label, and dragon level. Record whether a purchase changes the labels on the notice board. Treat comparisons from observed play as associations because purchases depend on game progress and available gold.
- Explore associations between numeric variables with scatter plots and offer grouping or filtering for categorical variables. Compare within relevant groups when selection strategy or dragon level may affect the result.

## Workflows and acceptance

### Manual play

- Starting a game shows its initial stats and loads the notice board.
- Solving an ad or buying an item shows the outcome and applies the returned stats. Fetch the notice board again to continue playing. Fetch the shop again to make another purchase.
- When lives reach zero, the page shows the final score and allows the player to start a new game.
- A failed request shows an error and records the HTTP status and response body when available.

## Stage 1 HTTP contract

Vue calls Spring under `/api/v1/games`. JSON responses use camelCase. `sessionId` identifies the local session in session-scoped Spring paths and the Vue route. Spring keeps the upstream `gameId` in its own records. `snapshotId` identifies the board the player saw. Session and snapshot inputs use canonical, hyphenated UUID syntax with case-insensitive hexadecimal digits. Treat the upstream `adId` as an opaque string and encode it as one path segment.

| Method and path | Success | Effect |
| --- | --- | --- |
| `POST /api/v1/games/start` | `201 Created` | Start and save a session. The request has no body. The `Location` header points to the session resource. |
| `GET /api/v1/games/{sessionId}` | `200 OK` | Read the last saved session state from PostgreSQL. |
| `GET /api/v1/games/{sessionId}/messages` | `200 OK` | Fetch the upstream board, save a snapshot, and return its ID and ads. |
| `POST /api/v1/games/{sessionId}/solve/{adId}` | `200 OK` | Validate the selection and submit one solve. Return the game result and updated session state. |
| `GET /api/v1/games/{sessionId}/history` | `200 OK` | Read saved solve attempts in recorded order from PostgreSQL. |

### Start and restore a game

The start response and the session read share a shape. On start, `Location` points to `/api/v1/games/{sessionId}`, and Vue navigates to `/games/{sessionId}`. After a reload, Vue reads the session and history. Spring fetches a board only in response to an explicit `GET /messages` request. Vue may request a fresh board automatically once the board comparison workflow is available.

```json
{
  "sessionId": "00000000-0000-4000-8000-000000000001",
  "status": "ACTIVE",
  "closeReason": null,
  "lives": 3,
  "gold": 0,
  "level": 0,
  "score": 0,
  "highScore": 0,
  "turn": 0
}
```

The initial lifecycle statuses are `ACTIVE` and `INTERRUPTED`, with `UPSTREAM_NOT_FOUND` as the close reason. The proposed `COMPLETED` status and `NO_LIVES` close reason are pending the zero-lives experiment. Session reads remain available at zero lives and after interruption.

### Fetch the board

The wrapper adds the snapshot ID to the upstream list. `reward` is numeric. `probability` is the upstream label or `null` when missing. An empty board returns `messages: []` with a snapshot ID. The most recent successful board fetch is the current snapshot. Serve this response with `Cache-Control: no-store`.

An explicit board GET may call upstream for an `ACTIVE` session at zero lives to support the zero-lives experiment. `HEAD /messages` returns `405 Method Not Allowed` with `Allow: GET` and performs no board capture.

```json
{
  "snapshotId": "00000000-0000-4000-8000-000000000002",
  "messages": [
    {
      "adId": "ad-1",
      "message": "Help a neighbor settle a dispute over a pot",
      "reward": 9,
      "expiresIn": 7,
      "probability": "Walk in the park"
    }
  ]
}
```

### Solve an ad

The request body identifies the snapshot used for selection.

```json
{
  "snapshotId": "00000000-0000-4000-8000-000000000002"
}
```

The result keeps the upstream solve fields and adds local identifiers and lifecycle information. `level` comes from the last saved state when the upstream response omits it.

```json
{
  "attemptId": "00000000-0000-4000-8000-000000000003",
  "sessionId": "00000000-0000-4000-8000-000000000001",
  "status": "ACTIVE",
  "closeReason": null,
  "success": true,
  "message": "You successfully solved the mission!",
  "lives": 3,
  "gold": 9,
  "level": 0,
  "score": 9,
  "highScore": 0,
  "turn": 2
}
```

An upstream game result with `success: false` still returns HTTP 200 and updates the session. If lives reach zero, return the recorded stats and keep the lifecycle status unchanged pending the experiment. Further solves return `409 SESSION_CLOSED` before dispatch. Invalidate the selected board once a solve is dispatched. A new board must be fetched before the next solve while the session is active and lives remain.

After a solve returns `SESSION_CLOSED`, Vue clears the displayed board and reads the saved session once. Apply the same action rules as on direct entry. An `ACTIVE` session with zero lives can explicitly fetch the board and cannot solve. An `INTERRUPTED` session offers a new game and hides board and solve actions. If the session read fails, preserve the last displayed stats and keep board and solve actions disabled. This recovery performs no automatic board fetch or solve retry.

### Read solve history

The Stage 1 response lists attempts oldest first. An existing session with no attempts returns `attempts: []`. A dispatched solve with an unknown game outcome has `success: null` and `after: null`. Its `errorCode` identifies the request failure.

```json
{
  "sessionId": "00000000-0000-4000-8000-000000000001",
  "attempts": [
    {
      "attemptId": "00000000-0000-4000-8000-000000000003",
      "snapshotId": "00000000-0000-4000-8000-000000000002",
      "adId": "ad-1",
      "adMessage": "Help a neighbor settle a dispute over a pot",
      "reward": 9,
      "success": true,
      "message": "You successfully solved the mission!",
      "errorCode": null,
      "before": { "turn": 0, "score": 0, "gold": 0, "lives": 3, "level": 0 },
      "after": { "turn": 2, "score": 9, "gold": 9, "lives": 3, "level": 0 }
    }
  ]
}
```

### Errors

Return a JSON body with a stable `code` and a human-readable `message`. Add `attemptId` when a solve was recorded. Only dispatched solves appear in solve history.

| HTTP status | Code | Behavior |
| --- | --- | --- |
| `400` | `INVALID_REQUEST` | Reject malformed requests, including malformed session or snapshot UUIDs and a missing snapshot ID. |
| `404` | `SESSION_NOT_FOUND` | The local session UUID is valid but unknown. |
| `409` | `STALE_SELECTION` | The snapshot is outdated or the ad is absent from it. Vue can refresh the board. |
| `409` | `SOLVE_IN_PROGRESS` | A solve is already in flight for this session. |
| `409` | `SESSION_CLOSED` | The session is closed or a solve was requested with zero lives. Session and history reads remain available. |
| `409` | `UPSTREAM_NOT_FOUND` | The upstream solve failed with `HTTP_STATUS` and status 404. Record the attempt as unknown and close the local session as interrupted. Vue reloads the saved state and offers a new game. |
| `502` | `UPSTREAM_ERROR` | The upstream call failed or returned an unusable response. Keep the last saved stats. Vue shows the error and leaves retries to an explicit user action. |

```json
{
  "code": "UPSTREAM_NOT_FOUND",
  "message": "The game API could not find this game or ad. Start a new game to continue.",
  "attemptId": "00000000-0000-4000-8000-000000000004"
}
```

## Open questions

| Question | Blocks | Decision or next evidence |
| --- | --- | --- |
| How do ad hints, expiration, and shop items affect the chance of reaching 1,000 points? | Automated strategy and acceptance verification | Play manually and inspect the responses. |
| How do the board, shop, and reputation operations behave at zero lives and after idle time? | Automatic completion transition and final Vue action rules | Compare archived manual QA results after the shop listing and reputation investigation are available. |
| What visual treatment works for the game page and navigation? | Vue visual design | Review representative page states before choosing a design. |
| How fresh is each reputation observation, and does investigating affect game state? | Attribution of reputation changes | Inspect the game state and turn around investigation and solve requests. |
| Which persistence schema and Vue chart renderer fit the data and required interactions? | Analytics implementation | Prototype the first chart against a small captured dataset. |
