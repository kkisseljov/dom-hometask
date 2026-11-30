# Repository Guidance

## Start with the task

- Read [README.md](README.md) for scope, setup, and checks. Read the relevant parts of [DOMAIN.md](DOMAIN.md) and inspect the target code before editing.
- Distinguish assignment requirements, agreed decisions, proposals, and current behavior. Surface conflicts or ambiguities that affect acceptance. Take routine implementation decisions within the agreed scope and report material assumptions.
- Before changing an agreed decision or preparing a handoff, check the affected requirements and workflows. Call out any conflict and its practical consequence where the decision is being reviewed.
- Preserve user edits and keep changes focused on the current task. Write repository documentation in English. Use portable examples such as `HomePage` and `UserProfile` in reusable conventions.
- When adding an application or build tool, check ignore rules for its generated output and local build artifacts.

## Handoff and review

- Keep one main session, two separate review sessions (Spring and Vue), and a fresh implementation session for each task. This keeps each agent's limited context focused on its responsibilities. Record decisions and handoff evidence in the relevant repository documents so a replacement session can resume the work.
- The main session owns `DOMAIN.md`, `PLAN.md`, shared documentation, and contract decisions. Check the implementation against domain and assignment requirements. Review the test scenarios, assertions, and execution results. Check whether the tests cover the main workflow and consequential failures and whether their assertions establish the expected behavior, including persisted state when it matters for acceptance. Record coverage gaps and the acceptance decision with the developer.
- The Spring and Vue reviewers each own code quality and technical review for their stack. Write an English implementation brief, review the implementer's report, diff, and tests, and prepare an English polishing brief. Return agreed fixes to the original implementation session when available. After reviewing the fixes, send the main session the entry points, checks actually run, unresolved findings, and any contract decisions needed.
- Each reviewer owns their stack's `AGENTS.md`. After polishing, turn recurring findings into checkable rules with short reusable examples. On the next task, check whether the fresh implementation session applied the updated guidance and refine rules that still need clarification.
- Give each fresh implementation session a brief with the target application, expected behavior, acceptance criteria, references, and decisions reserved for review. Use the review to assess how well a fresh session can work from the brief and repository instructions. Use a stack-specific skill when applicable. Ask for a title with the stack and task ID when the editor supports it, such as `Java Spring — S2-01`.
- Keep each reviewer focused on their stack and task. Load the relevant brief, contract section, changed files, and tests. Bring shared decisions to the main session and use the agreed contract to coordinate across stacks.
- For a change that affects both stacks, complete the backend work and finalize its observable contract first. If Vue needs to adapt, add a separate frontend task in `PLAN.md` after the backend contract is final. Link the agreed contract and response examples in that brief so the Vue reviewer can work from them.
- Check that a developer can find the entry point, follow the behavior from a bounded set of files, and verify it through the repository and diff.

## Organize for navigation

- Read the conventions for the affected application, [Spring](apps/backend-spring/AGENTS.md) or [Vue](apps/frontend-vue/AGENTS.md).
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

## Verification and documentation

- Verify through the normal application entry points. Prioritize the main workflow and consequential failure cases. Use disposable data for checks that write or delete records.
- In multi-step tests, use short comments to identify the purpose of each major block so the scenario can be understood by scanning the comments. Group related assertions and separate groups with blank lines. For longer fluent chains, put each call after the receiver on its own line.
- Keep try-with-resources headers short. Declare long resource initializers immediately before their own resource scope. Open dependent resources inside the enclosing scope so an initialization failure still closes previously opened resources.
- Keep README setup and verification commands aligned with the implementation. Record substantive business decisions in DOMAIN.md. Document relevant verification gaps before handoff.
