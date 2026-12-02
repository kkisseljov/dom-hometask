# Domain and API contracts

This document describes the current gameplay, saved data and HTTP API. See [PLAN.md](PLAN.md) for delivery status and [README.md](README.md) for setup.

## Assignment requirements

| ID | Requirement |
| --- | --- |
| R1 | Manual play supports Start, viewing and solving ads, buying shop items, and displaying score, gold and lives. It must be possible to reach 1,000 points. |
| R2 | Automated play starts a game, selects and solves ads, and runs until lives run out in normal play. It must reliably reach 1,000 points. Purchases are optional. |
| R3 | The web app is responsive, works across browsers and manages application state. |
| R4 | The solution validates inputs, handles errors and includes unit tests. |

Sources are the Visual Adventure, Scripting Adventure and Fullstack task overview.

## Gameplay and persistence

- Spring owns confirmed game state. Both play modes use the same gameplay services. Vue owns navigation, pending requests and display state. Reopening `/games/:sessionId` restores saved stats and history. The player explicitly loads the board.
- A successful board or shop capture selects a new snapshot. A failed capture preserves the selected snapshot. Solve and Buy require the item or ad from the current snapshot before dispatch. Both clear the board when dispatched and retain the shop snapshot. Vue currently reloads the shop for another purchase.
- Valid game responses update confirmed stats, including `success: false` and `shoppingSuccess: false`. Buy preserves the previous score and high score. Mugloar determines purchase eligibility and affordability. An active local session at zero lives can still request Buy or fetch the board. Solve is blocked at zero lives.
- Buy, Solve and reputation investigation share a per-session action lock. Rejection before dispatch preserves the selected snapshots and creates no attempt. After dispatch, record an unknown outcome when the upstream result is unavailable and retain the last confirmed stats. Mutations are never retried automatically.
- A recorded zero-lives result keeps the session available for saved reads and does not change the local lifecycle status. An upstream Solve HTTP 404 closes the session locally as `INTERRUPTED` with `UPSTREAM_NOT_FOUND`. Transport failures that happen after reading the HTTP status remain `UPSTREAM_ERROR`.
- Shop offers supply the displayed name and price. Local catalog descriptions are separate. A first observation of an unknown item registers it with `New item`. The seed describes `hpot` as `Observed effect: +1 life.` and records other seeded items as `Effect unknown`.
- Each successful investigation stores a separate observation, including repeated values. The recorded turn is the last confirmed turn before dispatch. Vue displays the latest observation and computes deltas from the two most recent measurements in exchange order.

## Gameplay HTTP contract

Gameplay routes use `/api/v1/games`. JSON responses use camelCase. `sessionId` identifies the local session in session-scoped Spring paths and the Vue route. Spring keeps the upstream `gameId` in its own records. `snapshotId` identifies the board the player saw. Session and snapshot inputs use canonical, hyphenated UUID syntax with case-insensitive hexadecimal digits. Treat the upstream `adId` as an opaque string and encode it as one path segment.

| Method and path | Success | Effect |
| --- | --- | --- |
| `POST /api/v1/games/start` | `201 Created` | Start and save a session. The request has no body. The `Location` header points to the session resource. |
| `GET /api/v1/games/{sessionId}` | `200 OK` | Read the last saved session state from PostgreSQL. |
| `GET /api/v1/games/{sessionId}/messages` | `200 OK` | Fetch the upstream board, save a snapshot, and return its ID and ads. |
| `POST /api/v1/games/{sessionId}/solve/{adId}` | `200 OK` | Validate the selection and submit one solve. Return the game result and updated session state. |
| `GET /api/v1/games/{sessionId}/history` | `200 OK` | Read saved solve attempts in recorded order from PostgreSQL. |

### Start and restore a game

The start response and the session read share a shape. On start, `Location` points to `/api/v1/games/{sessionId}`, and Vue navigates to `/games/{sessionId}`. After a reload, Vue reads the session and history. Spring fetches a board only in response to an explicit `GET /messages` request.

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

Sessions use `ACTIVE` or `INTERRUPTED`. An interrupted session records a reason, such as `UPSTREAM_NOT_FOUND` or `CLIENT_DISCONNECTED`. Session reads remain available at zero lives and after interruption.

### List saved sessions

`GET /api/v1/games` returns HTTP 200 with a paginated JSON object containing `items`, `page`, `size`, `totalElements`, and `totalPages`. The zero-based `page` defaults to 0 and accepts integers from 0 to 2147483647. `size` defaults to 20 and accepts integers from 1 to 100. Missing parameters use their defaults independently. Blank, repeated, non-integer, or out-of-range values and any supplied `sort` return HTTP 400 with `{"code":"INVALID_REQUEST","message":"The game request is invalid."}`.

The fixed order is `lastResponseAt DESC NULLS LAST, sessionId DESC` using PostgreSQL UUID order. Each item represents one session and includes `sessionId`, `playMode`, `profileVersion`, `status`, `closeReason`, `lastResponseAt`, `closedAt`, `lives`, `gold`, `level`, `score`, `highScore`, `turn`, and `latestReputation`. Timestamps use UTC ISO-8601. Include explicit nulls for missing profile, timestamps, close reason, stats, and reputation. Use the existing [reputation observation shape](#reputation-contract) and select the successful observation with the greatest exchange order for that session. The endpoint reads saved data and performs no upstream work.

A page beyond the available rows returns an empty `items` array with the requested page and size and actual session totals. For example, with two saved sessions and `page=3&size=2`:

```json
{"items":[],"page":3,"size":2,"totalElements":2,"totalPages":1}
```

An empty database returns zero for both totals.

After applying defaults and validating both parameters, return the same `400 INVALID_REQUEST` if `page × size` exceeds 2147483647. Compute the offset using a long. For example, `page=2147483647&size=1` is valid and `page=2147483647&size=100` is invalid. If gameplay updates saved data during the read, the page, totals, and reputation may reflect different committed states.

### Fetch the board

The wrapper adds the snapshot ID to the upstream list. `reward` is numeric. `probability` is the upstream label or `null` when missing. An empty board returns `messages: []` with a snapshot ID. The most recent successful board fetch is the current snapshot. Serve this response with `Cache-Control: no-store`.

Each message includes `estimatedProbability`, a JSON number from 0 to 1 from the saved mission difficulty catalog. Match by the exact published difficulty label, including decoded labels. Return explicit `null` if the label or its estimate is missing and a numeric zero for a measured zero. Read the catalog once per board response without recalculating it or saving the estimate on the board ad.

Each message includes an explicit `encrypted` source marker. Missing and JSON-null markers are returned as `null`. Preserve the original JSON value for other markers, including unsupported values. For a successfully normalized ad, return the decoded `adId`, `message`, and `probability`. For ads left as received, return their original fields and keep the existing manual Solve behavior. The marker identifies the source format independently of whether normalization succeeded. Manual Solve uses the ID returned by the current board.

The explicit backfill normalizes `board_ad` in place and records successful normalization in `encoding_normalized`. Preserve local IDs, attempt references, and the original NDJSON. Reserve original IDs within each snapshot and leave a row as received if its decoded ID conflicts with another original ID or multiple candidates have the same decoded ID. Solve History reads the normalized ID and message from the linked ad. Run backfill with gameplay and imports stopped, and reload any board opened before backfill.

An explicit board GET may call upstream for an `ACTIVE` session at zero lives. `HEAD /messages` returns `405 Method Not Allowed` with `Allow: GET` and performs no board capture.

```json
{
  "snapshotId": "00000000-0000-4000-8000-000000000002",
  "messages": [
    {
      "adId": "ad-1",
      "message": "Help a neighbor settle a dispute over a pot",
      "reward": 9,
      "expiresIn": 7,
      "probability": "Walk in the park",
      "estimatedProbability": 0.83,
      "encrypted": null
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

An upstream game result with `success: false` still returns HTTP 200 and updates the session. If lives reach zero, return the recorded stats and retain the lifecycle status. Further solves return `409 SESSION_CLOSED` before dispatch. Invalidate the selected board once a solve is dispatched. A new board must be fetched before the next solve while the session is active and lives remain.

After a solve returns `SESSION_CLOSED`, Vue clears the displayed board and reads the saved session once. Apply the same action rules as on direct entry. An `ACTIVE` session with zero lives can explicitly fetch the board and cannot solve. An `INTERRUPTED` session offers a new game and hides board and solve actions. If the session read fails, preserve the last displayed stats and keep board and solve actions disabled. This recovery performs no automatic board fetch or solve retry.

### Read solve history

The response lists attempts oldest first. An existing session with no attempts returns `attempts: []`. A dispatched solve with an unknown game outcome has `success: null` and `after: null`. Its `errorCode` identifies the request failure.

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
| `409` | `SOLVE_IN_PROGRESS` | The session action lock prevents this solve from dispatching. |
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

## Shop and reputation HTTP contract

Use the existing `/api/v1/games/{sessionId}` base path and the gameplay session ID and error conventions. Item IDs are opaque strings.

Vue encodes the Buy item ID as a single path segment. Mocked Vue tests verify the outgoing encoding for an ID containing a slash. Whether the running Spring connector accepts and binds `%2F` as part of a single item ID is deferred. Verify the full request with a mocked upstream before relying on slash-bearing IDs.

| Method and suffix | Response | Effect |
| --- | --- | --- |
| `GET /shop` | `200` with `shopSnapshotId` and `items` | Fetch upstream offers and save the current shop snapshot. Each item has `id`, `name`, `cost`, and the local catalog `description`. Send `Cache-Control: no-store`. |
| `HEAD /shop` | `405` with `Allow: GET` | Return without fetching upstream offers or saving a shop snapshot. |
| `POST /shop/buy/{itemId}` | `200` with `attemptId`, `shoppingSuccess`, and the saved session fields | Accept a JSON body with `shopSnapshotId`. Save the purchase result and update the session. A valid upstream rejection still returns HTTP 200. |
| `GET /shop/history` | `200` with `sessionId` and `attempts` | Read saved purchases in exchange order. Return an empty array for a known session with no purchases. |
| `POST /investigate/reputation` | `200` with the created observation | Capture one upstream observation after an explicit action. The request has no body. |
| `GET /reputation/history` | `200` with an array of observations | Read all successful observations in ascending dispatch order from PostgreSQL without an upstream call. Return `[]` for a known session with no observations. |

### Shop examples

```json
{
  "shopSnapshotId": "00000000-0000-4000-8000-000000000010",
  "items": [
    { "id": "hpot", "name": "Healing potion", "cost": 50, "description": "Observed effect: +1 life." }
  ]
}
```

Buy request:

```json
{ "shopSnapshotId": "00000000-0000-4000-8000-000000000010" }
```

Buy response:

```json
{
  "attemptId": "00000000-0000-4000-8000-000000000011",
  "sessionId": "00000000-0000-4000-8000-000000000001",
  "shoppingSuccess": true,
  "status": "ACTIVE",
  "closeReason": null,
  "gold": 58,
  "lives": 4,
  "level": 0,
  "score": 108,
  "highScore": 0,
  "turn": 5
}
```

A purchase history entry contains `attemptId`, `shopSnapshotId`, `itemId`, `itemName`, `cost`, `shoppingSuccess`, `errorCode`, `before`, and `after`. Stats in `before` and `after` contain gold, lives, level, and turn. When the outcome is unknown, `shoppingSuccess` and `after` are null. The price and name come from the selected offer.

A missing or malformed shop snapshot ID returns `400 INVALID_REQUEST`. An outdated snapshot or an item absent from it returns `409 STALE_SELECTION` before dispatch. If another gameplay mutation holds the session's action lock, reject Buy before dispatch with `409 ACTION_IN_PROGRESS`. Keep the existing `409 SOLVE_IN_PROGRESS` code for a Solve rejected by that lock, including when Buy holds it. A failed upstream call returns `502 UPSTREAM_ERROR` with `attemptId` when a Buy attempt was recorded. Only sent Buy requests appear in purchase history.

### Reputation contract

POST returns the observation below directly. Each GET array entry has the same shape. `lastKnownTurn` is the saved turn immediately before dispatch and is null when unknown.

```json
{
  "observationId": "00000000-0000-4000-8000-000000000012",
  "exchangeOrder": 6,
  "observedAt": "2026-11-29T12:00:00Z",
  "lastKnownTurn": 5,
  "people": 0.2,
  "state": 0,
  "underworld": 0
}
```

Investigations may dispatch at zero lives and after local closure when the session has an upstream game ID. A known session without an upstream game ID returns `409 SESSION_CLOSED`. Reject a competing investigation before dispatch with `409 ACTION_IN_PROGRESS` when Buy, Solve, or another investigation holds the shared action lock.

Preserve saved stats, session status, and both current snapshots on success and failure. Failed upstream investigations return `502 UPSTREAM_ERROR` and leave saved observations available. Local session and history reads remain available regardless of playability.

## Automated play

An automated profile composes rules that each propose an action and priority. Rules see the same `DecisionContext`. The runner dispatches the highest-priority proposal and resolves ties in profile order. It executes workflows sequentially with a default 200 ms pause between upstream actions. A database-wide lease allows one automated run across CLI and HTTP.

After acquiring the lease and successfully saving Start, the runner reads the saved mission difficulty catalog once for each profile. The immutable catalog remains available to rules for the whole run. An empty catalog is valid. A read failure stops the run before the first gameplay action and reports the saved session ID. A failed Start has no saved session and leaves the catalog unread.

| Profile | Selection behavior |
| --- | --- |
| `random-with-shop-v2` | Selects random eligible missions. Considers a random affordable Buy from turn five and at least five confirmed turns after the pre-dispatch turn of the last Buy. A dispatched rejection counts. Unaffordable opportunities remain open, and turn jumps do not trigger catch-up purchases. |
| `random-with-healing-v1` | Selects random eligible missions and prioritizes `hpot` at one life. |
| `estimated-reward-with-healing-v1` | Uses the same healing rule and maximizes saved success estimate × reward among eligible ads matched by exact label. Includes measured zero and small samples, breaks exact ties randomly, and falls back to random eligible ads when all estimates are missing. |
| `least-sampled-with-healing-v1` | Uses healing and ranks eligible nonblank labels by successes + failures + unknown outcomes. Unseen labels count as zero. Breaks ties randomly among ads and falls back to random eligible ads if all labels are blank or absent. |
| `rot13-probe-with-healing-v1` | Uses healing, then prefers the first successfully normalized ROT13 ad on the current board. Falls back to random eligible ads. |
| `reputation-after-solve-v1` | Uses healing and estimated-reward selection, with a measurement after each successful Solve while lives remain. |
| `reputation-after-solve-5-turn-min-v1` | Uses healing and estimated-reward selection, with the interval rule below. |

Ordinary mission rules select only ads whose source marker is absent or null. Capture an unknown board before selection. Stop if a captured board has no eligible ads and no other action applies. Solve uses the exact ad and snapshot IDs. Healing captures an unknown shop at one life and at least 50 gold. With a saved shop it uses the offered price. A rejected potion purchase suppresses another attempt until lives change. Profiles reuse current offers after Buy.

Track the first confirmed turn at or above 1,000 separately from the final score and stop reason. A game can finish normally below target. An unknown mutation outcome ends the run without retry. CLI execution failures return a nonzero exit status. Store the profile key in `game_session.profile_version`.

### Automated play CLI and HTTP stream

CLI output uses readable messages at INFO. JSON action and summary payloads are available at DEBUG. The runner emits decisions before dispatch and confirmed results afterward. The logger and HTTP stream share a formatter.

- `GET /api/v1/autoplay/profiles` returns HTTP 200 and a JSON array of registered profile keys in registry order.
- `POST /api/v1/autoplay/runs` accepts JSON `{"profile":"random-with-healing-v1"}`. Invalid or missing input returns HTTP 400 with `{"code":"INVALID_REQUEST"}`. An unregistered key returns HTTP 400 with `{"code":"UNKNOWN_PROFILE"}`. Validate before opening the stream.
- A valid launch returns HTTP 200 with `Content-Type: text/plain; charset=UTF-8` and `Cache-Control: no-store`. Flush LF-delimited lines incrementally. The terminal line starts with `SUMMARY ` followed by JSON with `sessionId`, `profile`, `stopReason`, `stats`, and `firstTargetTurn`. Missing values are explicit nulls. EOF without a terminal line is incomplete. A competing launch returns only the summary with `RUN_IN_PROGRESS` and dispatches no Start.

Stop the run on the first observed stream write or flush failure. An already dispatched workflow may finish and commit. Dispatch no further gameplay requests after detecting the failure. If Start saved a session that is still active, record `INTERRUPTED` with `closeReason: CLIENT_DISCONNECTED` and `closedAt` in a short session transaction under the run lease. Preserve confirmed stats, snapshots, `lastResponseAt`, and any earlier closure. Release the lease even if saving the interruption fails. If only writing the summary fails after the run has finished, preserve the saved game result.

### Automated reputation investigation

The after-Solve profile investigates once after each Solve with `success: true` while lives remain. The interval profile requires at least one successful Solve since Start or the previous successful investigation, and a current confirmed turn of at least five for the first observation or at least the previous observation's `lastKnownTurn + 5` thereafter. Buy and unsuccessful Solve can advance the turn without clearing a pending measurement. A successful investigation consumes the pending measurement and updates the latest known reputation. Multiple successes before the threshold still produce one measurement. Investigation does not supply a new confirmed turn. At zero lives, dispatch no investigation. Investigation failure stops the run with a nonzero exit and preserves the prior confirmed state.

- A successful Solve at turn four followed by a Buy that confirms turn five yields an investigation at turn five.
- After an investigation at turn six, a successful Solve at turn ten followed by an unsuccessful Solve at turn eleven yields an investigation at turn eleven. Further failed solves alone yield no observation.
- An unsuccessful Solve at turn five with no preceding success yields no observation. A successful Solve at turn six yields the first observation and sets the next threshold to eleven.

## Analytics

The mission difficulty catalog uses exact upstream labels. An explicit CLI refresh discovers nonblank labels on unencoded or successfully normalized ads, including ads with no attempts. It recomputes the saved catalog in one transaction using committed Solve attempts linked to the exact ad. The estimate is successes divided by successes plus failures. Unknown outcomes are counted separately, and rows without known outcomes have a null estimate. Every row receives the same calculation time for a refresh. The estimates summarize observed play.

### Mission difficulty HTTP contract

`GET /api/v1/analytics/mission-difficulties` returns HTTP 200 and a bare array of saved rows in ascending raw label order using PostgreSQL `COLLATE "C"`. An empty catalog returns `[]`. The request reads saved rows without refreshing the catalog or calling Mugloar. Counts are integers. An available estimate is a JSON number from 0 to 1. An available calculation time is a UTC ISO-8601 timestamp. Serialize missing values explicitly as null. A clean installation loads the bundled project estimates with their original calculation timestamp. The migration preserves previously calculated rows. A refreshed row with no known outcomes has null probability and the shared refresh timestamp.

```json
[
  {
    "label": "Gamble",
    "successCount": 2,
    "failureCount": 3,
    "unknownCount": 1,
    "estimatedProbability": 0.4,
    "calculatedAt": "2026-12-01T10:00:00Z"
  }
]
```

## Saved data and exchange archive

| Table | What one row represents |
| --- | --- |
| `game_session` | A local session with an opaque upstream ID when known, play mode, profile version, confirmed stats and lifecycle metadata. Upstream IDs can repeat across sessions. |
| `board_snapshot`, `board_ad` | A successful board capture and its ads, including the ones never selected. Each ad retains its reward, expiration, difficulty label and additional JSON fields. |
| `shop_item`, `shop_snapshot`, `shop_offer` | A catalog entry, a successful shop capture and an offer with its observed name and price. |
| `solve_attempt`, `purchase_attempt` | A dispatched action linked to its exact ad or offer. Stores the exchange order, before and after stats when known, and outcome or error details. |
| `reputation_observation` | A successful investigation with exact decimal values, pre-dispatch turn, time and exchange order. |
| `mission_difficulty` | One exact difficulty label with saved counts, probability estimate and calculation time. |

Join by local session ID and exchange order when comparing an action with earlier buys or measurements. Aggregate related events before joining when the analysis needs one row per Solve. Preserve unknown outcomes and missing observations as null. See the [schema and class map](apps/backend-spring/README.md#database-schema).

The upstream client writes one append-only NDJSON file per local session in `.game-exchanges` by default. Manual and automated runs share the directory and record `playMode`. Each exchange has a stable ID and a per-session order assigned before dispatch. Record the request before sending, then append the response or transport error before parsing or updating the database. Keep the original response body when available and record any observed HTTP status and content type even if reading the body fails. Omit credentials. An exchange without a captured outcome remains unknown.

New board and shop snapshots use the capture exchange UUID. Archived Solve and Buy requests identify the originating capture, including legacy boards whose local snapshot ID differs. The archive directory is configurable. See the [archive reference](apps/backend-spring/README.md#game-api-client-and-exchange-archive).

## Manual upstream observations

- **Score target.** A manual game reached 1,077 points at turn 37 and finished with 1,981. Several automated games finished above 3,000. [Live results](README.md#top-completed-games)
- **Turn cost and board freshness.** A successful investigation consumed one turn without returning a turn field. One board's ads went from seven to six turns remaining. After a later investigation consumed the last remaining turn, Solve from the saved board returned HTTP 400. A rejected Buy also advanced the turn in a live game.
- **Shop effects.** A successful `hpot` purchase cost 50 gold and added one life. Purchases of `cs`, `gas`, `wax`, `tricks` and `wingpot` each added one reported level. `ch` and `iron` each added two. The effect of items on later Solve success remains unknown.
- **Game over and idle time.** Messages, Investigate and Shop returned HTTP 410 with `{"status":"Game Over"}` immediately after lives reached zero. A separate direct upstream Buy at zero lives also returned 410. In another game with three last confirmed lives, the same operations returned HTTP 404 after about 53 minutes without requests. The expiry threshold remains unknown.
- **Encoded ads.** Live Solve returned HTTP 200 for seven decoded Base64 IDs and one decoded ROT13 ID. The ROT13 attempt returned a valid `success: false` outcome. In one sample, Base64 ads began with Infiltrate or Investigate and ROT13 ads began with Kill. The trigger for encoded ads and their effect on underworld reputation remain unknown.
- **Reputation and mission mix.** In one game, the last 15 measurements stayed near 5.5 people, −6 state and 0 underworld. Later boards were dominated by defense missions. Reputation bounds and associations between mission mix, score, level and reputation remain hypotheses.
