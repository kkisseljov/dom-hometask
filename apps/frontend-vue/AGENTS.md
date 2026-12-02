# Vue frontend conventions

Apply the [repository guidance](../../AGENTS.md) for code readability, verification, and handoff. Read the applicable [task brief](../../PLAN.md) and [HTTP contract](../../DOMAIN.md) before editing. Bring changes to observable behavior to the main project session.

## Formatting

- Before final verification, run IntelliJ IDEA's `reformat_file` tool on Vue source files changed for the task when the tool is available. IDEA reads the root [`.editorconfig`](../../.editorconfig) automatically. Read that file when diagnosing unexpected formatter output or changing the configuration.
- Review the formatted diff and adjust it by hand where needed. Follow the root and Vue `AGENTS.md` conventions if the formatter produces a different result. For example, keep a short two-argument call compact when that makes it easier to scan, and put calls with more than three arguments or over the repository's line-width target on multiple lines.
- Keep IDEA's output for details the conventions leave open, including indentation and statement terminators. Existing file style alone does not override these defaults.
- Before adding a formatting rule during review, check IDEA's Code Style options and the current `.editorconfig`. Verify uncertain behavior with Reformat Code on a representative example. If IDEA can express the agreed style, prefer configuring it in `.editorconfig`. Record a rule here only when an expectation still requires human judgment or the formatter cannot enforce it reliably.
- Keep formatting changes within the sections affected by the task and preserve existing user edits and intentional layout. Apply the same conventions by hand if the IDEA tool is unavailable.

### Template layout

- For an element with attributes and text or an interpolation as its content, put the opening tag, indented content, and closing tag on separate lines. For example, write `<h2 id="profile-heading">`, `Profile`, and `</h2>` on three lines. Keep short text-only elements without attributes inline, as in `<h1>Home</h1>`.
- Separate distinct sibling sections or groups of view states with one blank line. For example, separate a toolbar, loading and empty messages, and the list they describe. Keep related elements together and preserve the adjacency required by `v-if`, `v-else-if`, and `v-else`.

## Source organization and naming

- Put application setup, the router, navigation, and route pages in `src/app`. Give each route page its own kebab-case folder, such as `src/app/pages/user-profile/UserProfilePage.vue`.
- Put product capabilities in `src/features`, product-independent components and infrastructure in `src/core`, and static resources in `src/assets`. The app may depend on features and core. Features may depend on core. Keep dependencies acyclic and pass application-owned navigation actions to features where needed.
- Group related files inside a feature when a folder makes the capability easier to find. For example, `features/profile/contact/` can contain `ContactList.vue`, `ContactCard.vue`, and `contactTypes.ts`.
- Use PascalCase for SFC filenames and component tags, such as `ContactCard.vue` and `<ContactCard />`. Use lower camel case for TypeScript modules such as `profileApi.ts` and `profileTypes.ts`. Begin composable names with `use`, as in `useUserProfile.ts`.
- Name component CSS after its component, such as `ContactCard.css`. Use kebab-case for global CSS, such as `element-defaults.css`. Place tests beside the subject using `<subject>.test.ts`, as in `UserProfilePage.test.ts`. Put shared setup and fixtures under `test/`.

## Component contracts

- Use Vue SFCs with `<script setup lang="ts">` and typed props and emits. Keep presentation components small, with inputs that describe what they render and events that describe user intent.
- Extract a self-contained template section that renders an object or collection into a presentation component. For example, `ProfileCard` renders a profile and `ProfileList` renders a collection of profiles. The parent supplies the data and handles coordination. The extracted component owns its markup, formatting, and local display behavior. Keep individual fields inline.
- Pass an object when a component renders that object as a whole. For example, `ContactCard` accepts one `Contact` and emits `edit` with its ID. `ContactList` renders the list and forwards the intent. The page coordinates the edit and calls the feature operation. Feature API modules own HTTP calls and response handling.
- Keep coordination at the nearest owner that has the necessary context. A list can own how it renders its items. A page owns route parameters, loading and error views, and navigation. Put feature-specific state and operations beside the capability that owns them.

## Shared UI, layout, and styles

- Add product-independent UI primitives in `src/core/ui` as current screens need them. Prefix shared UI components with `Dom`, such as `DomLayout.vue` and `DomContainer.vue`.
- Let `DomLayout` own responsive zones and their landmarks. The app supplies navigation and routing. For example, `App.vue` fills the layout's navigation slot with `RouterLink`s and passes `RouterView` as its main content. Add `DomContainer` when pages share width and padding rules.
- Use small slot contracts where callers need to vary presentation. A future `DomField` could take a `label` prop and a `value` slot for text, an icon with a text equivalent, or an accessible tooltip trigger. A `DomFields` wrapper can own a shared grid when several screens need it. Introduce these primitives when a screen needs them.
- Keep global tokens and element defaults in `src/core/css`. Use `--dom-*` custom properties for shared values and `rem` for typography and spacing where scaling is useful. Keep short component rules in a scoped SFC style block. Colocate longer styles and load them with `<style scoped src="./ContactCard.css">`.
- Choose a semantic root when it describes the content, such as `<article>` for a self-contained card. Vue applies fallthrough attributes to a single root by default. In a multi-root component, explicitly bind `$attrs` to the intended element when callers need to pass classes, IDs, ARIA attributes, or listeners.

## Verification and review

- Exercise behavior through the normal page or component entry point. When automated tests issue requests, intercept them at the Spring HTTP boundary using contract fixtures. Fail on unhandled requests and reset handlers between tests. Automated Vue tests must never reach the live game API. Keep manual Spring, live API, and NDJSON checks separate from the automated suite.
- Give nontrivial HTTP mock handlers scenario-specific names, such as `failedProfileUpdateHandler`, so `server.use(...)` shows which responses the test arranges. Format multiline `it.each` case objects with one property per line and keep the case table visually separate from the test callback.
- When a test verifies that a fixture is rendered, read the actual values from the DOM and derive the expected values from explicitly named fixture fields. Put nontrivial actual and expected expressions in separate variables before comparing them. Give fields distinct fixture values when swapping them would be a bug.
- When comparing identifiers from the route and response, follow the HTTP contract's equality rules. For a case-insensitive profile UUID, test an uppercase URL with the matching lowercase response ID and a response containing a different UUID.
- When an action must preserve an existing selection, arrange the selection before the action and check it on success and on consequential failure. For example, submit the original selected contact after a profile refresh and assert the contact list was fetched only once.
- The Vue review session owns technical review and this file. Follow the [shared workflow](../../AGENTS.md#handoff-and-review) to brief the implementer, review the work, and issue a polishing brief. After polishing, clarify Vue guidance based on recurring findings and verify it with the next implementation session.
- Follow the affected route through its page, feature, and tests. Check the diff against the brief and these conventions.
- When polishing is complete, report the checks actually run, unresolved findings, and contract decisions to the main session. The main session owns final domain and acceptance review.
