# Local-Coding-AI — repository review (1.10.2)

**Review date:** 21 December 2026
**Repository:** `DeepakCurio/Local-Coding-AI` (private)
**Reviewed baseline:** clean `main`, commit `1a436a8`, tag `v1.10.2`
**Working result:** source and documentation changes are local and uncommitted; nothing was pushed.

## Executive summary

This is already a substantial local-first Android coding agent, not a blank shell: Kotlin/Compose UI, llama.cpp inference, workspace-scoped file access, patch preview/approval, policy-checked tools, test/build execution, web research, a controlled WebView browser, and API discovery/probing are present. The blueprint gap analysis confirms that several important guardrails are already implemented. The review therefore focused on confirmed defects and specific blueprint gaps rather than adding a cloud backend or dependencies without a demonstrated need.

Three confirmed issues were addressed in code: Android notification permission was requested at startup without a meaningful result handler; the Settings category index displayed a stale hardcoded version; and API discovery described all page references as GET-only even though only the probe operation is GET-only. The built-in procedure registry was expanded to cover the blueprint's six core procedures and its trigger matching was made token-boundary-aware. Focused unit tests were added, but **no Gradle test or Android build completed** because this environment has no Android SDK. These changes are source-reviewed, not build- or device-verified.

## Confirmed findings and changes

| Priority | Confirmed issue | Change made | Verification state |
|---|---|---|---|
| P1 | `AppRoot` requested `POST_NOTIFICATIONS` on app startup and discarded the permission callback result. Users received no contextual explanation or clear denial/recovery route. | The launch-time request was removed. Diagnostics now presents the permission state, explains why the permission is used, lets the user initiate the request, observes the result, and links to the app's notification settings. The app remains usable when denied. | Source reviewed. Runtime grant/deny, return-from-settings, and foreground-service behavior **not device-tested**. |
| P2 | The Settings category index hardcoded version `1.1.0`, stale against the reviewed `1.10.2` build. About already used build metadata. | Category index now reads `BuildConfig.VERSION_NAME` and `VERSION_CODE`. | Source reviewed; build unavailable. |
| P2 | `ApiDiscoverTool` labelled discovered page references “GET only,” implying the references themselves had been verified as GET endpoints. Discovery only finds references; `api_probe` sends GET. | Output now calls them unverified page references and states precisely that `api_probe` sends GET only. | Source reviewed; no live host/API integration test performed. |
| P2 | The built-in registry had only three of the blueprint's six core procedures; matching used substring containment, so a trigger like `test` could match inside `testability`. | Added test-driven development, technical research, and repository exploration procedures. Matching now normalizes prompts and triggers through the planner tokenizer and checks token boundaries. | Focused selection and regression tests added; **not run** because Android SDK is absent. |

Implementation is in `AppRoot.kt`, `SettingsScreen.kt`, `SkillRegistry.kt`, `SkillRegistryTest.kt`, and `ApiTools.kt`. The audit/specification updates are in `ANDROID_PERMISSION_AUDIT.md`, `DIAGNOSTICS_SPEC.md`, `UI_UX_AUDIT.md`, and `BLUEPRINT_GAP_ANALYSIS.md`.

## Blueprint assessment

The repository's existing `docs/BLUEPRINT_GAP_ANALYSIS.md` maps the blueprint's layers and phases to real code. The source review supports its core distinctions:

- **Present:** bounded project instructions (`AGENTS.md`), scoped workspace rules, context assembly, local tools and policy checks, patch approval, model/runtime management, local audit logging, and some verification based on actual test/build exit codes.
- **Partial or absent:** no explicit per-task risk assignment or final independent diff-review stage; no subagents, model router, MCP/plugin surface, or held-out evaluation runner; memory lacks validation/provenance fields.
- **Security boundary:** no arbitrary shell in this build; web access is user-enabled and guarded; external skill installation is not supported. These omissions are reasonable for a local-first mobile app until permissions, resource limits, and isolation are designed, rather than gaps to fill indiscriminately.

The added skill procedures remain prompt text compiled into the app; they do not add tools, network access, or permissions. The API reverse-engineering procedure is retained alongside the six blueprint core procedures.

## Browser and API capability assessment

The repo already contains relevant capabilities; they should not be described as newly added:

- Web research and a controlled WebView browser are documented in `docs/BROWSER_AGENT.md` and `docs/TOOLS.md`.
- Browser automation is a separate user-controlled setting from ordinary web research.
- `api_discover` extracts endpoint-like references from fetched pages. This is discovery, not proof that the endpoint works, is public, or uses a particular method.
- `api_probe` makes a GET request and reports response metadata/JSON shape. This is not a general API client: the reviewed implementation does not provide arbitrary POST/PUT/DELETE calls, authenticated sessions, HAR capture, or automatic credentials. A 401/403 must be reported, not bypassed.
- The appropriate product boundary for this app is read-only, explicitly enabled research/probing unless a future design adds narrow, transparent consent and stronger request/credential controls. No new API dependency was warranted for the reviewed behavior.

## UI/UX and accessibility review

The existing UI audit records earlier redesign work: categorized Settings pages, appearance controls, separated workspace navigation, diagnostics/About, clearer model setting consequences, contrast measurements, and chat-copy/markdown improvements. This review adds the notification permission and stale-version findings to that record.

Remaining known UX/accessibility work, not represented as fixed here: Compose UI/instrumentation coverage; real-device inspection of light mode; TalkBack traversal; large font scaling (including 200%); reduced-motion behavior; and expanded/complete diff viewing (the existing audit marks this partial). The notification flow is user-initiated and explained, but its platform dialog and lifecycle behavior still need device verification. Refer to `docs/UI_UX_AUDIT.md` for the detailed inventory.

## Skills and library decisions

Research used the official Android runtime-permission and Compose accessibility guidance, the Agent Skills format specification, and the Superpowers project and procedure references [1–5]. The resulting choices were:

1. **Adapt procedures; do not install a third-party skill pack into the APK.** The Agent Skills format supports progressive disclosure and optional resources/scripts, but a mobile app needs an explicit review, pinning, provenance, and permission model before importing executable content. A few short, reviewed procedures fit the current built-in registry and preserve the app's no-external-install boundary.
2. **Use Superpowers as a methodology reference, not a wholesale dependency.** It is a broader multi-harness workflow/plugin project; importing the full pack would add scope and runtime surface without improving the concrete defects found in this Kotlin app. The registry now has local TDD, debugging, review, security, research, and repository-mapping procedures, plus its existing API procedure.
3. **Do not add libraries speculatively.** No confirmed capability gap justified a new runtime dependency. Compose is already the UI toolkit, and the browser/API tools exist. A dependency should be considered only against a specific requirement, maintenance status, license, APK/RAM cost, and offline behavior.

**TDD caveat:** the new tests were added, but the test-first red/green cycle could not be demonstrated in this environment because the Android build could not initialize. Do not treat the tests as passed.

## Verification and limitations

- `git diff --check` completed with no whitespace errors.
- Checked `SettingsScreen` call sites: the only call is in `AppRoot`, and it was updated to pass the new permission actions/state.
- Attempted `./gradlew testDebugUnitTest --no-daemon`; Gradle stopped because SDK location could not be found (`ANDROID_HOME` unset and no `local.properties` / `android.jar`). **No unit test results were produced.**
- No Android SDK, emulator, or physical device was available; no APK build, permission prompt, layout, TalkBack, font-scaling, light-mode, or foreground-service behavior was verified.
- No live API endpoint was probed as part of this code review.
- No changes were committed or pushed. Existing user changes, if any, were not present in the clean reviewed baseline; the current work remains in the sandbox working tree.

## Recommended next steps

1. Run `./gradlew testDebugUnitTest` and the project’s applicable assemble/build tasks on an Android-SDK-equipped runner; resolve compile/test failures before merging.
2. Verify notification grant, denial, app-settings recovery, API 32 and API 33+ behavior, and long-running foreground jobs on representative devices/emulators.
3. Add focused Compose UI tests for Settings navigation and the permission states, then inspect TalkBack, larger font scales, light mode, and reduced motion.
4. Prioritize the blueprint's independent final-diff review and a small held-out evaluation runner before considering subagents or a model router.
5. Keep API access read-only until an explicit, narrow design exists for authenticated requests and mutation permissions.

## Sources

External sources consulted on 21 December 2026:

1. Android Developers, [Request runtime permissions](https://developer.android.com/training/permissions/requesting) — request in context, explain rationale where appropriate, handle results, and degrade gracefully.
2. Agent Skills, [Specification](https://agentskills.io/specification) — required metadata and optional scripts/resources with progressive disclosure.
3. `obra/superpowers`, [GitHub repository](https://github.com/obra/superpowers) — broader workflow/plugin pack reviewed as an alternative, not installed.
4. Android Developers, [Accessibility in Jetpack Compose](https://developer.android.com/develop/ui/compose/accessibility) — semantics, scalable content, traversal, and inspection/testing guidance.
5. `obra/superpowers`, [test-driven-development procedure](https://raw.githubusercontent.com/obra/superpowers/main/skills/test-driven-development/SKILL.md) — consulted as a methodology reference.

Repository evidence: `docs/BLUEPRINT_GAP_ANALYSIS.md`, `docs/UI_UX_AUDIT.md`, `docs/ANDROID_PERMISSION_AUDIT.md`, `docs/DIAGNOSTICS_SPEC.md`, `docs/BROWSER_AGENT.md`, `docs/TOOLS.md`, and the implementation paths listed above.
