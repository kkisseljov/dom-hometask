# Repository Guidance

## Before editing

- Read [README.md](README.md) for setup and checks, [PLAN.md](PLAN.md) for scope and status, and the relevant contract in [DOMAIN.md](DOMAIN.md). Inspect the code and the conventions for the affected application. [Spring](apps/backend-spring/AGENTS.md) · [Vue](apps/frontend-vue/AGENTS.md)
- Distinguish requirements, agreed decisions and current behavior. Raise any conflict that affects acceptance or materially changes the work. Resolve routine choices within the agreed scope and report material assumptions.
- Prefer existing project patterns and standard framework behavior. Before proposing custom logic or stronger guarantees, identify the concrete failure it prevents and whether it matters to this task.
- Preserve user edits and keep the diff focused. Write repository documentation in English. When introducing a new application or tool, check ignore rules for generated output.

## Handoff and review

Keep one main session, one persistent Spring review session, one persistent Vue review session, and a fresh implementation session for each task. This keeps each session's limited context focused. Record decisions and verification in repository documents so work can resume after a session is lost.

- **Main session.** Own `DOMAIN.md`, `PLAN.md`, shared documentation and contract decisions. Check the implementation against the assignment and agreed behavior. Read the test scenarios and assertions alongside the results. Verify that they establish the expected behavior for the main workflow and consequential failures, including committed state where relevant. Record the acceptance decision and coverage gaps with the developer.
- **Reviewers.** Own technical quality and the conventions for their stack. Write the implementation brief in English. Review the report, diff and tests. Check whether a developer can find the entry point, follow the workflow and verify it from the diff. Send agreed fixes in an English polishing brief to the original implementer when available. Send the main session the entry points, checks actually run, unresolved findings and contract decisions. Use each fresh implementation to check whether the brief and conventions were sufficient. Turn recurring findings into checkable rules with short, portable examples and check their application on the next task.
- **Implementers.** Start each task from the brief and repository guidance. The brief identifies the target app, expected behavior, failure cases, acceptance criteria, references and decisions reserved for review. Include one example of the main workflow and one consequential failure when the sequence matters. Use a stack-specific skill when applicable and give the session a stack and task title if supported, such as `Java Spring — S2-01`.

For changes across both stacks, finalize the backend contract first. If Vue needs to adapt, track it as a separate task and link the accepted contract and response examples in its brief.

## Code organization and readability

- Organize code around capabilities with searchable names and clear entry points. Keep related logic close to its owner and dependencies explicit and acyclic. Use the affected application's conventions for package and folder structure.
- Document consequential assumptions and ordering where they apply. Use a `TODO` for concrete deferred work and include the task ID when one exists.
- Put each argument, parameter or entry on its own line when a call, declaration, array, JSON object or TypeScript type has more than three entries or exceeds about 115 characters including indentation. Put the closing delimiter on its own line.
- Name non-obvious validations and break long conditions into named checks. Use blank lines to group related operations.
- Keep Java try-with-resources headers short. Put long initializers just before their own resource scope. Initialize dependent resources inside the enclosing scope so a failure still closes resources already opened.

## Verification and documentation

- Verify through the normal entry point and exercise the main workflow and consequential failures. Use disposable data for checks that write or delete records.
- In multi-step tests, use short comments for major phases, group related assertions and put longer fluent chains on separate lines. Reuse stable test fixtures and keep values that explain the scenario visible at the call site.
- Keep setup and verification commands current in the READMEs. Record substantive behavior and contract decisions in `DOMAIN.md`, and status, acceptance evidence and remaining work in `PLAN.md`.
