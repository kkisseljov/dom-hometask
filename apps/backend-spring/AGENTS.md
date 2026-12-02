# Spring backend conventions

Apply the [repository guidance](../../AGENTS.md) for handoff, code readability, and verification. Read the applicable HTTP contract in [DOMAIN.md](../../DOMAIN.md). Bring proposed changes to observable behavior to the main project session.

## Capability boundaries

- Name packages for the capability they own. A workflow that calls upstream and saves a snapshot can use `captureBoard`, while a saved read can use `readBoardSnapshots`. Keep the lock, dispatch, and persistence in the service transaction.
- Keep an external client in an integration package named for the provider. For example, `integration.mugloar.MugloarClient` owns Mugloar calls and exchange capture, while `infrastructure.http.HttpTransport` remains provider-independent.

## HTTP controllers and records

- Keep routes, status and header handling, and HTTP error translation in the controller. Delegate business rules and transaction ownership to the service. For example, `UserProfileController` delegates an update to `UserProfileService.updateProfile` and maps the result to the HTTP response.
- Give each HTTP record used directly by an endpoint or error handler its own file in the controller's feature package. For example, keep `UpdateUserProfileRequest.java` and `UserProfileResponse.java` next to `UserProfileController.java`. Keep JSON annotations and simple mapping factories with the response. A payload type used only by `UserProfileResponse`, such as `Preferences`, can be nested inside it.
- Keep input-format parsing separate from HTTP error translation. For example, when a contract requires canonical UUID syntax, a package-private `UuidParser` can parse profile IDs from paths and JSON without depending on Spring or domain exceptions. The controller maps parse failures to the contracted response, and the service handles lookup for valid IDs.
- Put shared HTTP response wrappers in `infrastructure.http` and domain-independent parsers in `infrastructure.http.binding`. For example, a profile list uses `PageDto<UserProfileResponse>` and supplies its size limits to `PageRequestParser`. The parser has no dependency on the profile feature or its error response.
- Match Java visibility to how the controller is called. For a controller used through Spring MVC, prefer package-private route and exception handler methods when their HTTP records are package-private. For example, declare `UserProfileResponse profile(...)` without a visibility modifier. If a handler is part of a public Java API, use signature types accessible to its callers.
- When moving HTTP handlers into separate controllers, reuse request parsing and error translation. For example, game controllers use `GameRequestIds` with `CanonicalUuidParser`. Verify malformed input and the expected error JSON through each affected route.

## Workflow readability

- Put one blank line where the work changes purpose, such as between loading data, validating it, and building a response. Keep a value and its immediate check together. Use the same grouping inside loops and lambdas.
- When a condition or ternary is hard to scan on one line, break at the logical operators or put each branch on its own line. Keep short expressions together when their parts are easy to read at a glance.
- When a method makes several passes over a collection, use brief comments to distinguish each pass when the loop headers look alike. For example, `ProfileImport` first reserves external IDs across the batch and then builds the rows with validated IDs.
- In a formatter's JavaDoc, show a representative rendered value when field order, separators, or escaping matter. For example, document a delivery update as `RESULT DELIVERED order="42" | attempts=1` and check that the example matches the formatter.
- Qualify enum values at references in workflow code. For example, use `DeliveryOutcome.REJECTED` and `RunStopReason.INTERRUPTED` so the value's role is visible where it is used. An enum switch already identifies the type in its selector, so its case labels may stay unqualified.
- Construct a simple result where its fields are known. For example, `new DeliveryResult(DeliveryOutcome.COMPLETED, receiptId)` keeps the outcome and receipt visible. Extract a helper when it owns a shared policy, such as translating a workflow failure into a result.

In this example, the guard stays next to the value it checks. The blank line marks the start of response mapping.

```java
var profile = profiles.findById(profileId);
if (profile.isEmpty()) {
    return ResponseEntity.notFound().build();
}

var response = UserProfileResponse.from(profile.get());
return ResponseEntity.ok(response);
```

## Automated workflows

- Pass strategy settings from the profile when profiles may tune them independently. For example, a delivery profile supplies the retry interval and priority to its retry rule. Document what omitting a setting means and test that case.
- Give execution, confirmed state transitions, and reporting identifiable owners. For example, `DeliveryRunner` selects a command and decides when to stop, `DeliveryActionExecutor` calls the workflow service, and `DeliveryRunState` applies confirmed results. Build one read-only decision view from run state per arbitration pass. A skipped step can be recorded in reporting or progress without an executable command.
- Keep formatting and event types in a reporting package when CLI and HTTP share them. For example, `delivery.reporting` may use decision commands and confirmed data. The runner and adapters use reporting without introducing a dependency from reporting back to execution.
- When the same settings travel together through a workflow, give the group a name. For example, pass `DeliveryOptions` and `events` to `run` and `dispatch`. Put the delivery settings in `DeliveryOptions` and keep the event consumer visible at the call site.

## Workflow transactions

- Document which service entry point opens the transaction, which helper acquires locks, and when the locks are released. For example, `UserProfileService.updateProfile` opens a write transaction and calls a helper whose Javadoc requires a caller transaction and specifies that the profile row stays locked through commit.
- When a write calls an upstream API, document what happens to the archive and database if the call or commit fails. For example, an invalid upstream profile leaves no profile row. An exchange archived before a later database failure remains available for recovery. Use `noRollbackFor` only when the workflow must commit a specific failure record, and verify that record after the HTTP response.
- When a JSON value determines classification or must be preserved, verify its type and precision through parsing and committed storage. For example, a device format marker of `1.000000000000000000000001` remains distinct from `1`, and the string `"1"` remains a string.

## Liquibase changelogs

- Use an XML master changelog with explicit includes. Place migration files under `features/<feature>/` relative to the master changelog. List includes in a single chronological order across features, with prerequisite migrations first. Append new includes and keep the existing order.
- Name files `db.changelog-<feature>-<yyyyMMddHHmm>-<short-action>.xml` and changesets `<yyyyMMddHHmm>-<seq>-<feature>-<action>`. Start the two-digit sequence at `01` in each file and increment it for each changeset. Use a descriptive action so the change can be identified in the file list, the master changelog, and `DATABASECHANGELOG`.
- Keep a merged changeset's ID, author, and changelog path stable. Preserve the contents and location of applied changesets. Make corrections in new changesets.
- Use `author="codex"` for new changesets created by Codex.
- Give constraints and indexes explicit names. Use preconditions with `onFail="HALT"` for destructive changes.
- For multiline self-closing elements, put `/>` on its own line aligned with the opening `<`, including before a blank line. Keep the first attribute on the opening line so a search for the attribute shows the operation. Align subsequent attributes with the first.
- Put the closing `>` of the multiline opening `<databaseChangeLog` tag on its own line, aligned with the opening `<`. Leave one blank line after it.
- Leave one blank line between top-level migration operations within a changeset, such as `createTable` and `addUniqueConstraint`.

For example, `features/user-profile/db.changelog-user-profile-202602221930-create-user-profile-table.xml` contains a changeset such as `202602221930-01-user-profile-create-user-profile-table`.

```xml
<addPrimaryKey tableName="user_profiles"
               columnNames="user_id"
               constraintName="pk_user_profiles"
/>
<addForeignKeyConstraint baseTableName="user_profiles"
                         baseColumnNames="user_id"
                         referencedTableName="users"
                         referencedColumnNames="id"
                         constraintName="fk_user_profiles_user"
/>
```

## Review checks

- The Spring review session owns technical review and this file. Follow the [shared workflow](../../AGENTS.md#handoff-and-review) to brief the implementer, review the work, and issue a polishing brief. After polishing, clarify Spring guidance based on recurring findings and verify it with the next implementation session.
- In the first review of a fresh implementation, record which relevant conventions the session applied and which still needed polishing. Compare the diff with the existing rule before adding a new example.
- Follow one route from its controller method to its service call and response record. Check that the route is easy to find and that the response record shows the JSON fields and any explicit null handling.
- When changing handler visibility, check that Spring still registers the routes, binds requests, and invokes exception handlers through HTTP. Check the IDE visibility inspection when available.
- Verify binding and serialization through HTTP when moving either responsibility. For example, exercise a malformed profile ID, a valid ID for a missing profile, and a successful update. Check the contracted statuses and JSON fields. Read persisted state after the response in a separate transaction when commit behavior matters. Run the PostgreSQL suites using the [backend README](README.md#verification-on-disposable-postgresql) and report passed, failed, and skipped counts.
