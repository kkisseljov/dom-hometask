# Implementation Plan

See the [requirements and API contracts](DOMAIN.md) for accepted behavior and the [handoff workflow](AGENTS.md#handoff-and-review) for review ownership.

## Stage 5 — Submission

| Item | Status | Evidence or remaining work |
| --- | --- | --- |
| Bundle mission difficulty estimates | Done | Liquibase seeds 11 labels from 1,870 known outcomes and two unknown outcomes. Tests cover new installations and upgrades that preserve existing calculations. The developer verified the migration on a populated database. |
| Publish live results | Done | The [top ten completed games](README.md#top-completed-games) use the local PostgreSQL history and require zero confirmed lives. |
| Reorganize automation reporting and Spring tests | Done | CLI and HTTP share the types and formatter in `automation.reporting`. The test suites separate mission selection, reputation, termination and shop catalog checks. The final Spring run passed 117 tests on Testcontainers PostgreSQL 17.12. |
| Polish source style and Javadoc | In progress | Focus on gameplay entry points, transaction boundaries and automation. Verify after the final code pass. |
| Update evaluator documentation | Done | The root README covers setup, verification, architecture and live results. The module READMEs hold operational details. |
| Deliver root Docker Compose | Done | Built from a clean source export and started PostgreSQL, Spring and Vue together. Verified 14 migrations on first boot and zero on restart, empty History, 11 bundled estimates and seven profiles. A mocked game verified incremental HTTP output through Nginx, a terminal summary and persistence in History and NDJSON. |

## Delivered stages

### Stage 1 — Manual game and saved history

- **S1-01a–d.** Delivered the PostgreSQL schema, Liquibase, upstream client and NDJSON capture, gameplay services and saved reads. Integration tests exercise the HTTP boundary and committed state.
- **S1-02a–c.** Delivered manual Start, board and Solve in Vue, with session restoration and saved attempt history.

### Stage 2 — Shop and reputation

- **S2-01–03.** Delivered shop capture, purchase history, and reputation investigation and history in Spring and Vue. Tests verify historical prices, exact decimal reputation, repeat observations, and action contention before dispatch.
- **S2-04.** Ran manual checks at zero lives and after idle time. The [live observations](DOMAIN.md#manual-upstream-observations) record the manual score target, turn costs and upstream failures.
- **S2-05–06.** Reorganized Spring gameplay and PostgreSQL tests by capability while preserving routes, archive ordering and migration IDs. The Testcontainers follow-up enabled Maven and IntelliJ test runs without a manually provisioned database.

### Stage 3 — Automated play

- **S3-01–02.** Delivered a paced CLI runner, shop snapshot reuse and the first healing profile. The developer verified both profiles live.
- **S3-03–05.** Delivered the mission difficulty refresh and read API, the Analytics page, and the expected-reward profile. Integration tests cover exact ad attribution, rollback, and a single catalog read per run.
- **S3-06, S3-09, S3-10.** Delivered encoded ad normalization and backfill, Vue source markers, and the ROT13 probe. Live Solve accepted decoded Base64 and ROT13 IDs. The [verification query](apps/backend-spring/src/test/resources/sql/automation/verify-rot13-probe-attempts.sql) links the ROT13 attempt to archive exchanges.
- **S3-07. Skipped.** Live smoke runs established that automated play can pass 1,000. A comparable series across independent runs was outside the submission scope, so reliability under R2 remains unmeasured.
- **S3-08.** Delivered the least-sampled profile. A live run reached 2,046 points and recorded 73 Solve attempts across 11 difficulty labels.

### Stage 4 — Automated play UI and session history

- **S4-01.** Delivered two opt-in reputation profiles and verified both live. Tests cover eligibility after a Buy or an unsuccessful Solve, preservation of confirmed state, and termination after investigation failure.
- **S4-02–03.** Delivered the shared readable CLI output and the HTTP stream, then the Vue launch and log view. Automated tests cover incremental delivery and cleanup after TCP reset. A curl run confirmed the busy response and relaunch after disconnect.
- **S4-04–05.** Renamed the stored profile column with a tested migration and delivered paginated History in Spring and Vue. Tests cover stable ordering, offset validation, latest reputation and empty pages. The Vue reviewer passed the build, type check and 84 tests.
- **S4-06. Deferred.** Add a mission type catalog with shared classification rules for capture and repeatable backfill. Keep unmatched ads unclassified.

## Remaining verification

- Slash-bearing IDs are encoded in Vue tests. Verify routing through the running Spring connector with a mocked upstream before relying on them.
- Confirm autoplay disconnect timing in a browser against Spring and through a buffering proxy if one is deployed.
- A History fixture with two measured sessions and different latest exchange orders would strengthen coverage of per-session reputation selection.
- Review the npm dependency advisories reported during installation.

## Manual board estimate

| Task | Status | Verification |
| --- | --- | --- |
| Spring response enrichment | Done | The [Messages contract](DOMAIN.md#fetch-the-board) matches saved estimates by exact label. PostgreSQL HTTP tests cover explicit null, zero, a positive estimate, and decoded labels. All 118 Spring tests passed. |
| Vue estimate display | Done | `Est. chance` displays whole percentages in table rows and mobile cards. Mounted tests cover positive, zero, null and omitted estimates alongside Solve. Build, type check and all 84 tests passed. |

## Follow-up ideas

- Retain the current shop snapshot in Vue after Buy and refresh it explicitly or after `STALE_SELECTION`.
- Support navigation-independent autoplay streaming and reconnect behavior.
- Add an idempotent NDJSON importer and verify recovery on an empty database.
