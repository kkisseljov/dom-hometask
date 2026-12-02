# Vue frontend conventions

Follow the [repository guidance](../../AGENTS.md) for readability, verification, and handoff. Read the relevant [task](../../PLAN.md) and [HTTP contract](../../DOMAIN.md). Bring contract changes to the main project session.

## Source organization and naming

- Put setup, routing, navigation, and route pages in `src/app`. Give each page a kebab-case folder, such as `src/app/pages/user-profile/UserProfilePage.vue`.
- Put product capabilities in `src/features`, product-independent UI and infrastructure in `src/core`, and static resources in `src/assets`. The app may depend on features and core. Features may depend on core. Keep dependencies acyclic.
- Use PascalCase for SFC files and tags, lower camel case for TypeScript modules such as `profileApi.ts` and `profileTypes.ts`, and `use` for composables such as `useUserProfile.ts`.
- Keep API data types in the feature's adjacent `*Types.ts` module, such as `profileTypes.ts`. Import them directly from that module in components, API code, and fixtures.
- Name external component CSS after its component and use kebab-case for global CSS.

## Component and API boundaries

- Use `<script setup lang="ts">` with typed props and emits. Extract self-contained template sections that render an object or collection into presentation components. For example, `ProfileCard` renders a profile and `ProfileList` renders a collection. Pass the object as a prop, keep individual fields inline, and let the component own markup, formatting, and local display behavior.
- Keep route state, navigation, loading, and action coordination in the page or nearest owner with the necessary context. Feature API modules own HTTP handling. For an agreed internal API, start with a typed response and HTTP error handling. Add runtime field validation or request cancellation when it addresses a concrete workflow need.

## Shared UI and styles

- Prefix product-independent components in `src/core/ui` with `Dom`. `DomLayout` owns landmarks and responsive layout, and the app supplies navigation through a slot. `DomPager` calculates page targets and emits the selected page.
- Use semantic roots where appropriate. In multi-root components, bind `$attrs` to the intended element when callers need to pass attributes or listeners.
- Keep global tokens and element defaults in `src/core/css`. Use `--dom-*` tokens and `rem` where scaling helps. Keep short styles scoped in the SFC and colocate longer styles, for example `<style scoped src="./ProfileCard.css">`.

## Formatting

- Run IDEA's `reformat_file` on changed Vue files when available, then review the diff. Follow the repository conventions and limit formatting to the affected code. Prefer [`.editorconfig`](../../.editorconfig) for rules the formatter can enforce.
- For an element with attributes and text or interpolation as its content, put the opening tag, content, and closing tag on separate lines. Keep short text-only elements without attributes inline, such as `<h1>Home</h1>`.
- Separate distinct sibling sections or groups of view states with a blank line. Preserve adjacency in `v-if`, `v-else-if`, and `v-else` chains.

## Verification and review

- Put mounted application suites in `test/integration/` and name them `<subject>.test.ts`. For example, `ProfilePage.test.ts` can open a route with the real router and mock the API through MSW. Keep shared setup, fixtures, and helpers under `test/`.
- Exercise the normal page or component entry point. Use MSW fixtures at the Spring HTTP boundary, fail on unhandled requests, and reset handlers between tests. Keep live upstream checks separate.
- Name nontrivial handlers for their scenarios, such as `failedProfileUpdateHandler`. Keep multiline `it.each` case tables visually separate from their callbacks and put each case property on its own line.
- Read displayed values from the DOM and derive expectations from named fixture fields. Use distinct values when swapping fields would be a bug. For nontrivial comparisons, name the actual and expected expressions before asserting.
- Follow the contract's identifier equality rules. For case-insensitive UUIDs, verify an uppercase URL with a matching lowercase response ID and a response with a different UUID. When an action must preserve a selection, verify it remains usable after success and relevant failure.
- The Vue reviewer owns this file. Follow the [shared review workflow](../../AGENTS.md#handoff-and-review) for briefs, review, and reporting checks and gaps.
