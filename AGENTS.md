# Repository Guidance

## Start with the task

- Read [README.md](README.md) for scope, setup, and checks. Read the relevant parts of [DOMAIN.md](DOMAIN.md) and inspect the target code before editing.
- Distinguish assignment requirements, agreed decisions, proposals, and current behavior. Surface conflicts or ambiguities that affect acceptance. Take routine implementation decisions within the agreed scope and report material assumptions.
- Before changing an agreed decision or preparing a handoff, check the affected requirements and workflows. Call out any conflict and its practical consequence where the decision is being reviewed.
- Preserve user edits and keep changes focused on the current task. Write repository documentation in English. Use portable examples such as `HomePage` and `UserProfile` in reusable conventions.
- When adding an application or build tool, check ignore rules for its generated output and local build artifacts.

## Handoff and review

The [review workflow experiment](#review-workflow-experiment) defines review ownership and handoff order while it is active.

- Keep design decisions and developer review in the main project session. Hand implementation to a focused session organized by feature and target application. Use a stack-specific skill when one exists for the task.
- Use separate implementation sessions for Vue and Spring. Review the diff and verification evidence with the developer in the main session. Send agreed fixes back to the session that implemented the change.
- A task brief includes expected behavior, acceptance criteria, the target application, relevant references, and decisions reserved for review. Agree on the observable contract before splitting coordinated frontend and backend work.
- Write implementation briefs for other agents in English.
- Ask the implementation session to use a title with its stack and task ID when the editor supports session naming. For example, `Java Spring — S1-01b`.
- Deliver a complete, reviewable slice. Report material decisions, the entry points and files needed to follow the flow, the checks actually run, and unresolved issues. Return implementation polish to the original working session when available.
- During review, check whether a developer can discover the entry point, understand the behavior from a bounded set of files, and verify it from the repository and diff. Update the task brief or convention when review identifies missing guidance.
- Capture stack-specific conventions as concrete, checkable examples. Consider creating a reusable skill when a workflow has been exercised and is worth repeating across tasks.

## Review workflow experiment

We are testing whether separate review sessions reduce the context needed for each task.

- The main session owns `DOMAIN.md`, `PLAN.md`, shared documentation, and contract decisions. It checks implementation and test evidence against the domain and assignment requirements, and records the acceptance decision with the developer.
- A Spring reviewer handles backend code review and a Vue reviewer handles frontend code review. The reviewer for the affected stack prepares English implementation and polishing briefs, reviews the relevant diff and tests, and returns agreed fixes to the original implementation session when available. Send the main session a short summary of actual checks, unresolved findings, and any contract decisions needed.
- Keep each reviewer focused on their stack and task. Load the relevant brief, contract section, changed files, and tests. Bring shared decisions to the main session and use the agreed contract to coordinate across stacks.
- For a change that affects both stacks, complete the backend work and finalize its observable contract first. If Vue needs to adapt, add a separate frontend task in `PLAN.md` after the backend contract is final. Link the agreed contract and response examples in that brief so the Vue reviewer can work from them.

## Organize for navigation

- Name capabilities with terms a developer would search for. Give each capability an identifiable entry point. Keep related rules and implementation details close to their owner and explain non-obvious placement or ordering at the call site.
- Near the affected code, document non-obvious assumptions and explain why they matter. Use a `TODO` for concrete follow-up work outside the current task. Describe what to revisit and when, and reference the task ID if one exists. Raise uncertainties that affect current correctness or the agreed contract during review.
- Use `app`, `features`, `core`, and `assets` as the starting point for frontend source organization. Application pages own routes, navigation, and page-level orchestration. Features own reusable product capabilities and receive navigation actions from the application as needed. Core holds product-independent UI and infrastructure. Assets hold static resources. Keep dependencies explicit and acyclic.
- Organize backend code by business capability with discoverable entry points. Make ownership of validation, authorization, persistence, and transactions visible. Choose internal boundaries based on concrete workflows and stack conventions. Introduce abstractions when a current responsibility justifies them.
- Keep stack-specific conventions and examples close to the implementation. Record why a material convention exists and how it can be checked.

## Code readability

- If a function or constructor call has more than three arguments, put each argument on its own line and put the closing parenthesis on the following line. Apply the same rule to parameter declarations and to arrays, JSON objects, and TypeScript type declarations with more than three entries. This keeps ordering visible and lets diffs identify individual changes.
- Aim for a line width of about 115 characters, including indentation. Use the same multiline layout for calls and declarations with three or fewer arguments when the single-line form exceeds that width.
- Give a non-obvious validation a name that states what it checks. Break long compound conditions into named boolean expressions that describe each part of the validation.
- Separate successive groups of related operations with one blank line. Aim for blocks of roughly five to seven lines where it helps the reader follow the flow.

```java
return createUserProfile(
        userId,
        displayName,
        locale,
        timeZone
);
```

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

## Verification and documentation

- Verify through the normal application entry points. Prioritize the main workflow and consequential failure cases. Use disposable data for checks that write or delete records.
- In multi-step tests, use short comments to identify the purpose of each major block so the scenario can be understood by scanning the comments. Group related assertions and separate groups with blank lines. For longer fluent chains, put each call after the receiver on its own line.
- Keep try-with-resources headers short. Declare long resource initializers immediately before their own resource scope. Open dependent resources inside the enclosing scope so an initialization failure still closes previously opened resources.
- Keep README setup and verification commands aligned with the implementation. Record substantive business decisions in DOMAIN.md. Document relevant verification gaps before handoff.
