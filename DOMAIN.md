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
| D10 | Order shop, board, and solve observations within a session by archive exchange order. Provide separate reads for solve and purchase history. | Agreed | Shop history review |
| D11 | Buy, Solve, and reputation investigation share a session action lock. Use `SOLVE_IN_PROGRESS` for a blocked Solve and `ACTION_IN_PROGRESS` for a blocked Buy or investigation. | Agreed | Shop and reputation concurrency review |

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
| `shop_item` | One catalog entry per upstream item ID. Stores the item name and a local description of its observed effect. Items first discovered during gameplay start with `New item`. |
| `shop_snapshot` | One successful shop fetch within a session. Stores the fetch time, last known turn at capture, and archive exchange ID. |
| `shop_offer` | One item within a shop snapshot, linked to the catalog by item ID. Keyed by snapshot and external item ID. Stores name and price as offered. |
| `purchase_attempt` | One dispatched purchase, linked to the selected shop offer. Stores the exchange ID and order, purchase result, and before and after gold, lives, level, and turn when observed. |

Snapshots belong to one session. A solve or purchase must reference an offer from that same session. A later snapshot may contain the same external ad or item ID with different observed values. Keep the old observations so historical attempts retain their original terms. Repeated purchases of the same item are separate attempts. Request failures can leave the result and after values unknown. A game-level failure with a valid response retains the returned stats.

The local session ID identifies each game record. Treat the upstream game ID as opaque and allow it to repeat.

For analyses of later solves, compare the order of attempts within the same session and use purchases with observed success before the solve. Keep a single row per solve in the analysis view, using aggregates or filters over purchase history so multiple purchases cannot duplicate a solve. Stage 1 implements sessions, board snapshots, ads and solves. Add shop tables with the shop slice.

Stage 1 uses application-assigned UUIDs for local records so their identifiers can be reused during archive import. A board ad has a local primary key and a unique pair of snapshot ID and upstream ad ID. A solve derives its session through the selected ad and snapshot. An unknown game outcome leaves success nullable independently of the request error code and HTTP status.

The start exchange ID is optional. Board snapshots and solve attempts require a stable exchange ID, unique within each table. A solve stores the archive exchange order. The upstream game ID is stored as optional text.

#### Proposed purchase history for analytics

- Store one `purchase_attempt` per dispatched Buy with the local session ID, selected shop offer, upstream item ID, exchange ID and order, observed HTTP status or error, nullable `shopping_success`, and before and after gold, lives, level, and turn where observed. Keep repeated purchases as separate attempts. The session and item must match the selected offer. Keep the price on that offer so a later change leaves the historical price intact.
- Store the archive exchange order and last known dragon level on new `board_snapshot` rows. Store exchange order on shop snapshots as well. Solve attempts already have an exchange order and before-level. Leave these new fields unknown for older rows unless they can be recovered from evidence.
- To find purchases before a board capture or before a Solve, use the local session ID and compare purchase exchange order with the target exchange order. Report observed successful purchases, purchase counts, or the time since a purchase. Treat an unknown result as unknown. Keep the original SQL row grain by using existence checks or aggregating purchase data per board or solve before joining.
- Start with an index on `purchase_attempt (session_id, exchange_order)`. Keep live inventory, repeat purchase restrictions, and permanent effects open until observed. A successful consumable purchase records an event and a state change. Add derived inventory only when item lifetime rules are known.

#### Purchase history endpoint proposal

Expose `GET /api/v1/games/{sessionId}/shop/history` as a read from PostgreSQL. Return dispatched purchase attempts in exchange order for current and past sessions. Each entry identifies the offer, item and historical price, nullable purchase result, before and after stats where available, and a request error when recorded. Return an empty list for a known session with no purchases and the existing session lookup errors for malformed or unknown session IDs. The Stage 1 solve history route continues to return solve attempts. Analytical queries can join both histories to board observations using local session ID and exchange order.

### Stage 2 shop behavior

- Seed the 11 observed item IDs in a separate Liquibase changeset. Insert missing IDs and preserve existing catalog rows. Give `hpot` the description `Observed effect: +1 life.` Seed `cs`, `gas`, `wax`, `tricks`, `wingpot`, `ch`, `rf`, `iron`, `mtrix`, and `wingpotmax` with `Effect unknown`.
- On a shop read, register only missing upstream IDs and initialize their description to `New item`. Keep description rules in catalog data. Refine descriptions in later changesets by item ID. Find an item's first recorded offer through `shop_offer` and `shop_snapshot`, and find the upstream body through the snapshot's exchange ID.
- Include the catalog description in the existing shop response. Use the snapshot offer for the displayed name, price, and session availability. Verify seed data, registration of an unknown ID, and preservation of an edited description on disposable PostgreSQL with mocked upstream responses.
- A Buy identifies the item and the current shop snapshot that supplied the offer. Validate session and offer identity locally and serialize purchases and solves within a session. A successful Shop capture replaces the current snapshot. A failed capture preserves it. Once replaced, the old snapshot remains available for history and returns `STALE_SELECTION` if submitted for a new Buy.
- Starting with the S3-01 Spring checkpoint, every dispatched Buy clears the current notice board and preserves the current shop snapshot, including on a rejected purchase or an unknown outcome. Keep both snapshots when the request is rejected before dispatch. Each dispatched Buy records its own attempt with the selected offer and archive exchange. The existing Vue flow asks the player to reload offers after Buy. A separate Vue task can adopt snapshot reuse after the Spring checkpoint is verified.
- A dispatched Solve invalidates the notice board and preserves the current shop snapshot. A later Buy can reference that offer while the session remains eligible. The upstream response determines the purchase outcome.
- Apply the returned gold, lives, level, and turn on a valid purchase response, including `shoppingSuccess: false`. Preserve the last known score and high score. Let the upstream API determine affordability, repeat purchase restrictions, and eligibility. During the experimental slice, zero lives alone does not block Buy for an active local session. The existing Solve guard at zero lives still applies.
- Keep the item price visible and leave Buy available for valid offers even if the displayed gold is below the price. Revisit hints and eligibility UX after manual observations show which rules and signals are useful to players.
- Return HTTP 200 and the updated saved stats for a valid Buy result, including when `shoppingSuccess` is false. Include the recorded purchase attempt ID in the result or error so Vue can refresh purchase history. Map upstream shop and purchase 404s to `UPSTREAM_ERROR` and retain the observed status without interrupting the session.
- Use the Shop exchange ID as the shop snapshot ID and record that reference in archived Buy requests. Verify on disposable PostgreSQL that a Buy in progress prevents a concurrent Solve from dispatching and that a dispatched Buy invalidates the previous board.

### Stage 2 reputation observations

- Use an explicit player action to investigate reputation. Save every successful measurement as its own row, including repeated values. Store the local session ID, archive exchange UUID as the observation ID, exchange order, observed timestamp, and exact decimal `people`, `state`, and `underworld` values. The session ID and exchange order allow PostgreSQL to relate measurements to Solve and Buy. Defer adding exchange order to the Solve and Buy HTTP histories until a consumer needs it.
- Record the latest known game turn at dispatch as context. The investigation response does not report a turn. Leave the saved game turn unchanged until an upstream response supplies a new value. Use exchange order within the session to relate each observation to board snapshots and solve attempts.
- Read saved reputation history on page entry or reload without requesting a new upstream measurement. Vue computes the delta from the two most recent successful measurements when both exist. A session with no measurement has unknown reputation.

### Proposed Stage 2 game layout

- Keep a shared game layout for `/games/:sessionId` and the proposed shop route `/games/:sessionId/shop`. The board and solve history occupy the game route. The shop occupies the other route and provides a link back to the same game. Keep stats visible in both views.
- Place `GameStats` and reputation side by side in the shared header on wide screens and stack them when space is limited. Show the latest observed reputation and use `DomStatDelta` for changes when a previous measurement exists.
- Put a purchase history strip below the header with the total recorded gold spent on successful purchases and a shop link on the right. Calculate observed spend from before and after gold where both are known. Keep unknown outcomes distinguishable. Decide the exact compact presentation during Vue review.

#### Exchange archive

Capture upstream HTTP exchanges at the Spring game API client in a dedicated append-only NDJSON archive, separate from diagnostic logs. Use one file per local session ID, allocated before calling game start, and record the upstream game ID when it becomes known. Give every exchange a stable ID and record its order, timestamps, operation, method and path, request body when present, HTTP status, content type, original response body as text, or transport failure. Include the snapshot identifier for a solve when available. Omit credentials from the archive.

`GameService` owns play mode, persists it with the game session, and supplies it as archive metadata. Retain `playMode` in the NDJSON so offline import can restore the original session mode without a guessed default. The HTTP transport receives only HTTP inputs.

Use the archived Messages exchange ID as the local ID for newly captured board snapshots. Keep existing local snapshot IDs in the gameplay API. The `snapshotId` in an archived Solve identifies the originating Messages exchange, including when a legacy snapshot has a different local ID.

Assign the exchange order within the local session before dispatch. The response or error retains the request's order, including failed exchanges. Offline import preserves the archived order.

When reading the response body fails after HTTP headers arrive, retain the observed HTTP status and content type in the transport-error record. The game outcome remains unknown. The documented Maven and IntelliJ launches use the repository root as the Spring working directory. Manual and automated runs share `.game-exchanges/<sessionId>.ndjson` there and are identified by `playMode`. An explicit archive directory can override the default.

Capture the request before dispatch and append the matching response or transport error before parsing it or updating the database. An exchange without a recorded outcome remains unknown. Keep the archive on persistent storage and copy it off the application host if recovery from host loss is needed. Verify recoverability by importing captured exchanges into an empty database using the stable IDs, then importing again and checking that history and counts stay the same. Import reads the archive locally and makes no upstream calls.

### Observations to retain

#### Manual upstream observations

- In automated smoke run `ec2c7185-c765-42e4-8ae7-a69e31e972fb`, `random-with-healing-v1` first reached 1,007 points at turn 40 (exchange 73) and ended with 1,518 points and zero lives at turn 91 (exchange 154). All 30 successful `hpot` purchases reused the same captured shop snapshot. Use independent runs to measure reliability.

- In the November 30 manual run `e97a3058-aace-4290-a00b-0bd5380c7650`, Solve first crossed the assignment target at exchange 70 with 1,077 points, turn 37, and three lives. The last Solve reported 1,981 points and zero lives at turn 82. This run demonstrates the manual score target in R1.
- The turn changes reported by Solve and Buy account for one turn per HTTP 200 investigation and one turn per Solve or Buy in this run, including the rejected potion purchase at exchange 4. Investigation did not return a turn. For example, Solve at exchange 6 reported turn 3, investigations at exchanges 8 and 10 returned 200, and the next Solve at exchange 12 reported turn 6. Keep `lastKnownTurn` as the saved pre-dispatch turn. Review board freshness after investigation before changing application behavior.
- In manual run `25f273a7-744e-4527-82ac-cb7f3ef03eb0`, the board held the same ten ad IDs before and after one successful investigation, and every `expiresIn` fell from 7 to 6 (exchanges 2–4). Five more investigations brought all ten ads to `expiresIn: 1` on the next board (exchange 10). After another investigation, Spring dispatched Solve for `KJ5m2LqO` from that saved board and upstream returned HTTP 400 with a generic Bad Request body (exchanges 11–12). The next board contained ten different IDs (exchange 13). Review current-board invalidation after investigation against this evidence.
- The run recorded 20 successful purchases across eight of the 11 catalog items. `hpot` added one life. `cs`, `gas`, `wax`, `tricks`, and `wingpot` each raised the reported level by one on purchase. `ch` and `iron` each raised it by two. These observations establish the reported stat changes in this run.
- In the same run, all 15 successful reputation observations from exchange 54 onward returned `people: 5.499999999999998`, `state: -6`, and `underworld: 0`. The board at exchange 53 still mixed rescue, escort, defense, and encoded ads. At exchange 69, nine of ten ads were defense missions. At exchanges 118, 151, and 161 all ten were defense missions. All ten at exchange 151 were labeled `Suicide mission`. Treat reputation bounds and reputation-driven mission selection as hypotheses. For automated play, compare board composition across independent runs at similar turns and dragon levels.
- Immediately after Solve reported zero lives at exchange 162, Messages, Investigate Reputation, and Shop returned HTTP 410 with `{"status":"Game Over"}` at exchanges 163 through 165. The run did not attempt a Buy at zero lives or repeat the reads after an idle interval.
- In a separate test, the developer called the upstream Buy endpoint directly at zero lives and observed HTTP 410 with `{"status":"Game Over"}`. This request bypassed Spring and has no local NDJSON entry.
- In manual run `afd24ad7-fd2c-4bf6-87e1-2dccfce8ea6f`, Start reported three lives, Messages returned 200, and Shop still returned 200 about nine minutes after the preceding Shop request (exchange 4). After a further 52 minutes 45 seconds without an archived upstream request, Buy for `wax`, Shop, Investigate Reputation, and Messages all returned HTTP 404 with an HTML Not Found body (exchanges 5–8). No Solve was dispatched in this run. The responses show that the upstream game became unavailable during the experiment. The expiry threshold and which requests affect it remain unknown.

- A manual Shop request returned a bare array of 11 offers with string IDs and names and numeric costs. The healing potion (`hpot`) cost 50. Five offers cost 100 and five cost 300.
- Manual Buy responses used boolean `shoppingSuccess`, despite the assignment API reference describing it as a string. The rejected purchase returned gold 0, lives 3, level 0, and turn 2. The developer observed one extra life after buying `hpot`. The response showed gold 58, lives 4, level 0, and turn 5. Neither response included score or high score. The reference says a rejected purchase can advance the turn. Board changes across a purchase remain to be checked.

- In the November 28 captures beginning `3401` and `aeca`, consecutive successful Messages responses retained unspent ads by `adId`. Removed ads had either been submitted to Solve or had one turn remaining in the preceding snapshot. In `aeca`, the board remained unchanged after a rejected Solve with HTTP 400. These are observations from two games.
- Across 21 adjacent board comparisons in `aeca76fc`, 20 removed ads had a Solve response with HTTP 200 and the other 15 had `expiresIn: 1` on the preceding board. The difficulty label stayed the same for every retained ad in this capture.
- The `aeca76fc` capture contains five distinct ads with `encrypted: 1`. Base64 decoding produced readable `adId`, `message`, and `probability` values. Exchange 41 sent the encoded ID and received HTTP 400. The board at exchange 42 matched exchange 40, including the expiration counts. Rewards and expiration arrived as numbers. Verification of the accepted ID format and support for encoded ads are deferred to a later slice.
- An S3-06 read-only query on 561 nonempty saved boards found marker `1` on 59 of 148 boards at last known turns 10–24 and 52 of 98 at turns 25–49. Marker `2` appeared on 17 of 98 boards at turns 25–49. Neither marker appeared on the 190 boards at turns 0–9 or the 125 at turn 50 or later. First captured appearances per session were at turns 16–19 for marker `1` across 11 sessions and 26–28 for marker `2` across seven. Both markers were observed at dragon level 0. Only one session per marker had an earlier saved reputation observation, with `underworld` at zero in both comparisons. Saved turns can lag after investigation, and successive boards can repeat ads. These observations support testing a turn association. They do not establish the upstream trigger.
- A read-only archive scan decoded the message and difficulty for 216 distinct encoded IDs, deduplicated by marker and raw ID. The 193 Base64 ads with marker `1` began with `Infiltrate` (98) or `Investigate` (95). Their most frequent difficulty label was `Suicide mission` (80). All 23 ROT13 ads with marker `2` began with `Kill`. Their labels were `Suicide mission` (13), `Impossible` (9), and `Playing with fire` (1). These counts describe advertised missions and difficulty labels. Decode and Solve acceptance are verified separately.
- Live ROT13 Solve acceptance was confirmed in `5459dc47-9675-47e6-bc55-d2e66471bb12`. Messages exchange 56 contained `YPGv7yQW` with marker `2`. Solve exchange 57 referenced that snapshot, submitted decoded ID `LCTi7lDJ`, and returned HTTP 200 with `success: false`, one life, and turn 30.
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

- S3-03 uses a `mission_difficulty` catalog keyed by the exact upstream label and seeded with known labels. Keep the raw upstream `probability` on each ad snapshot. An explicit CLI refresh discovers new nonblank labels on unencoded ads, including ads with no attempts, and recomputes the whole catalog in one transaction. Count committed manual and automated Solve attempts against the exact saved ad. The estimate is successes divided by successes plus failures. Count unknown outcomes separately. A zero denominator yields a null estimate. Use one calculation time per refresh. These estimates summarize observed play and may vary with mission type, level, and purchases.
- S3-06 extends discovery and outcome aggregation to successfully normalized ads with a nonblank stored difficulty label. Use their decoded labels and the exact local ad references on their Solve attempts. Exclude ads that remain encoded, even when their stored labels match catalog entries.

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

### Proposed automated strategy selection

An `AutoPlayProfile` combines decision rules under a versioned key such as `random-with-shop-v2`. Each rule can propose one action with a priority derived from the current decision context. Evaluate all rules against the same known state without upstream calls. The runner executes the highest-priority proposal and uses profile order to break ties. Keep a rejected or unavailable option from immediately repeating in the same decision cycle. Stop on an unknown mutation outcome.

The CLI lists profile keys and selects one with `--profile`. Persist the selected profile version with the run. Keep the game loop and shared request pacing independent of decision rules.

For every profile, the runner creates run state, acquires the run lock, and starts the game. After a successful Start and before the first decision, the runner reads the saved catalog once through `MissionDifficultyService`. An empty catalog is valid. Keep the immutable list in run state and expose it through `DecisionContext.missionDifficulties()` for the whole run. Rules use the estimates as needed. A failed Start does not read the catalog. On a catalog read failure, return a nonzero exit status and report the reason and saved session ID in the ordinary CLI summary. Send no further upstream calls. Count this as a started run that ended with an execution failure.

The `estimated-reward-with-healing-v1` profile reuses the healing rule and changes mission selection. The rule matches eligible unencoded ads by exact difficulty label and maximizes estimated probability times reward, including measured zero and small samples. Break exact ties randomly. If no eligible ad has an estimate, choose randomly among eligible ads. Preserve the empty-board behavior and pass the exact ad and snapshot IDs to Solve.

The CLI currently exposes `random-with-shop-v2`. It chooses a random eligible unencoded mission and begins considering random affordable purchases at confirmed turn five. After a dispatched Buy, including an observed rejection, the next Buy is eligible once the confirmed turn is at least five greater than the turn immediately before that dispatch. Turn jumps do not cause catch-up purchases. An unaffordable opportunity leaves eligibility open. Capture the shop when a purchase opportunity needs offers and reuse the current snapshot afterward. Compare captured prices with confirmed gold. Periodic sampling is a follow-up. An unknown Buy or Solve outcome stops the run without retry.

The CLI also exposes `random-with-healing-v1`. It chooses random eligible unencoded missions and gives `hpot` priority at one confirmed life. For an unknown shop, 50 confirmed gold is the capture threshold based on the observed potion price. This can defer discovery of a cheaper offer. With a current snapshot, use the captured price. An observed rejected potion purchase suppresses healing until the life count changes. The rule uses the latest confirmed purchase at the current life count, which covers this profile's only purchase type. An unknown Buy stops the run without retry.

The 1,000-point milestone measures the profile. A started game can end normally below target. Report the final score, milestone, and stop reason. An execution failure uses a nonzero CLI exit status. Count failed starts without a saved session separately from started games in baseline reports. Stage 3 stores the profile key in `game_session.strategy_version`. S4-04 renames the column to `profile_version` and preserves saved keys and nulls. Persistent failed-start or run termination status remains a follow-up.
- Compare success rates by difficulty label and task type with counts and uncertainty intervals. Allow filtering by dragon level and play mode.
- Compare advertised rewards across task types. Chart reputation changes by task type when before and after measurements are available.
- Inspect immediate changes after each purchase and compare later solve outcomes by purchased item, difficulty label, and dragon level. Record whether a purchase changes the labels on the notice board. Treat comparisons from observed play as associations because purchases depend on game progress and available gold.
- Check whether upgrades change solve success rates or the types of ads offered. Capture the purchased item, board snapshots before and after, turn, dragon level, and the latest available reputation observation. Compare a purchase with ordinary turn progression to distinguish item effects from regular board replacement.
- Check whether encoded ads appear more often at particular reputation levels, especially `underworld`. Compare sessions at similar turns and dragon levels when enough observations are available. The trigger for encoded ads remains unknown.
- Explore associations between numeric variables with scatter plots and offer grouping or filtering for categorical variables. Compare within relevant groups when selection strategy or dragon level may affect the result.

## Workflows and acceptance

### Automated play CLI and HTTP stream

S4-02 makes readable messages the default CLI output at INFO. Existing JSON action and summary payloads are available at DEBUG. Preserve CLI exit status semantics. Publish the chosen decision before executing its workflow and the confirmed result afterward. Render the readable messages once for the logger and the HTTP stream.

- `GET /api/v1/autoplay/profiles` returns HTTP 200 and a JSON array of registered profile keys in registry order.
- `POST /api/v1/autoplay/runs` accepts JSON `{"profile":"random-with-healing-v1"}`. Invalid or missing input returns HTTP 400 with `{"code":"INVALID_REQUEST"}`. An unregistered key returns HTTP 400 with `{"code":"UNKNOWN_PROFILE"}`. Validate before opening the stream.
- A valid launch returns HTTP 200 with `Content-Type: text/plain; charset=UTF-8` and `Cache-Control: no-store`. Flush LF-delimited lines incrementally. The terminal line starts with `SUMMARY ` followed by JSON with `sessionId`, `profile`, `stopReason`, `stats`, and `firstTargetTurn`. Missing values are explicit nulls. EOF without a terminal line is incomplete. A competing launch returns only the summary with `RUN_IN_PROGRESS` and dispatches no Start.

Stop the run on the first observed stream write or flush failure. An already dispatched workflow may finish and commit. Dispatch no further gameplay requests after detecting the failure. If Start saved a session that is still active, record `INTERRUPTED` with `closeReason: CLIENT_DISCONNECTED` and `closedAt` in a short session transaction under the run lease. Preserve confirmed stats, snapshots, `lastResponseAt`, and any earlier closure. Release the lease even if saving the interruption fails. If only writing the summary fails after the run has finished, preserve the saved game result.

### Automated reputation investigation

The after-Solve profile investigates once after each Solve with `success: true` while lives remain. The interval profile requires at least one successful Solve since Start or the previous successful investigation, and a current confirmed turn of at least five for the first observation or at least the previous observation's `lastKnownTurn + 5` thereafter. Buy and unsuccessful Solve can advance the turn without clearing a pending measurement. A successful investigation consumes the pending measurement and updates the latest known reputation. Multiple successes before the threshold still produce one measurement. Investigation does not supply a new confirmed turn. At zero lives, dispatch no investigation. Investigation failure stops the run with a nonzero exit and preserves the prior confirmed state.

- A successful Solve at turn four followed by a Buy that confirms turn five yields an investigation at turn five.
- After an investigation at turn six, a successful Solve at turn ten followed by an unsuccessful Solve at turn eleven yields an investigation at turn eleven. Further failed solves alone yield no observation.
- An unsuccessful Solve at turn five with no preceding success yields no observation. A successful Solve at turn six yields the first observation and sets the next threshold to eleven.

### Manual play

- Starting a game shows its initial stats. The player loads the notice board explicitly.
- Solving an ad or buying an item shows the outcome and applies the returned stats. Fetch the notice board again to continue playing. In the current Vue flow, fetch the shop again to make another purchase.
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

Starting with S3-06, each message includes an explicit `encrypted` source marker. Missing and JSON-null markers are returned as `null`. Preserve the original JSON value for other markers, including unsupported values. For a successfully normalized ad, return the decoded `adId`, `message`, and `probability`. For ads left as received, return their original fields and keep the existing manual Solve behavior. The marker identifies the source format independently of whether normalization succeeded. Manual Solve uses the ID returned by the current board.

The explicit S3-06 backfill normalizes `board_ad` in place and records successful normalization in `encoding_normalized`. Preserve local IDs, attempt references, and the original NDJSON. Reserve original IDs within each snapshot and leave a row as received if its decoded ID conflicts with another original ID or multiple candidates have the same decoded ID. Solve History reads the normalized ID and message from the linked ad. Run backfill with gameplay and imports stopped, and reload any board opened before backfill.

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
      "probability": "Walk in the park",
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

## Stage 2 HTTP contract for review

The shop and reputation contracts are agreed for `S2-01` and `S2-02`, respectively.

Use the existing `/api/v1/games/{sessionId}` base path and Stage 1 session ID and error conventions. Item IDs are opaque strings.

Vue encodes the Buy item ID as a single path segment. Mocked Vue tests verify the outgoing encoding for an ID containing a slash. Whether the running Spring connector accepts and binds `%2F` as part of a single item ID is deferred. Verify the full request with a mocked upstream before relying on slash-bearing IDs. The existing Buy route and payload stay in effect.

| Method and suffix | Response | Effect |
| --- | --- | --- |
| `GET /shop` | `200` with `shopSnapshotId` and `items` | Fetch upstream offers and save the current shop snapshot. Each item has `id`, `name`, `cost`, and the local catalog `description`. Send `Cache-Control: no-store`. |
| `HEAD /shop` | `405` with `Allow: GET` | Return without fetching upstream offers or saving a shop snapshot. |
| `POST /shop/buy/{itemId}` | `200` with `attemptId`, `shoppingSuccess`, and the Stage 1 saved session fields | Accept a JSON body with `shopSnapshotId`. Save the purchase result and update the session. A valid upstream rejection still returns HTTP 200. |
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

Preserve saved stats, session status, and both current snapshots on success and failure. Failed upstream investigations return `502 UPSTREAM_ERROR` and leave saved observations available. Local session and history reads remain available regardless of playability. Use S2-04 to check whether investigation advances the upstream turn or changes offer availability.

## Open questions

| Question | Blocks | Decision or next evidence |
| --- | --- | --- |
| Do some shop items change Solve success rates for a limited number of turns after purchase? | Automated purchase strategy | Compare Solve outcomes at different turn offsets after observed successful purchases of the same item with comparable attempts without that purchase. Account for advertised difficulty, mission type, dragon level, and reputation. Use the turn difference to test the duration and exchange order to establish which purchase came first. |
| Does score affect which missions appear, possibly through a hidden mission tier? | Automated mission selection strategy | Compare board composition, advertised difficulty, and rewards across independent runs with different scores at similar turns, dragon levels, and observed reputation. Check whether any changes recur around the same score ranges. |
| Does successfully solving an encoded ad increase `underworld` reputation? | Stage 3 mission selection experiments | Verify which ID the upstream Solve endpoint accepts. Then compare reputation observations immediately before and after a successful Solve, with no intervening Buy or other Solve, and repeat with comparable unencoded ads. Account for the turn spent on each investigation. |
| How do ad hints, expiration, and shop items affect the chance of reaching 1,000 points? | Automated strategy and acceptance verification | Play manually and inspect the responses. |
| How do the board, shop, and reputation operations behave at zero lives and after idle time? | Automatic completion transition and final Vue action rules | Compare archived manual QA results after the shop listing and reputation investigation are available. |
| What visual treatment works for the game page and navigation? | Vue visual design | Review representative page states before choosing a design. |
| How fresh is each reputation observation, and does investigating affect game state? | Attribution of reputation changes | Inspect the game state and turn around investigation and solve requests. |
| Which persistence schema and Vue chart renderer fit the data and required interactions? | Analytics implementation | Prototype the first chart against a small captured dataset. |
