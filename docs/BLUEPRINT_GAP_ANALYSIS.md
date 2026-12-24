# Blueprint gap analysis

Source: `AI_Coding_Agent_Engineering_Blueprint.md` (20 December 2026, 1,044 lines).
This maps every layer and phase in it to what this repository actually does, and
records the decision for each gap. Nothing below is claimed as working unless the
code exists and a test ran.

## Layers (blueprint §3)

| Layer | In this repo | Status |
|---|---|---|
| System instruction | `ContextAssembler.systemPrompt` — identity, inspect-before-claim, patch approval, tests need exit 0, untrusted-content rule, workspace state | **present**, short and stable |
| Project instructions | `ProjectInstructions` reads a bounded root `AGENTS.md` and injects it as untrusted data | **added in 1.6.0** |
| Scoped rules | `ScopedRules` reads `.localmind-rules` from the workspace: per-path `approval` / `read-only` / `deny`, enforced in `FileStore` (reads, listings, search) and in `AutoWritePolicy` | **added in 1.7.0** |
| Task brief | the user's message + `TaskPlanner.Plan` | present, implicit |
| Skills | `SkillRegistry`: seven procedures compiled into the app, selected by kind + token-boundary trigger score, injected one per turn | **present**, built-in only |
| Subagents | none | **gap** — deliberately: one 2B model on one phone |
| Hooks | `PolicyGate`, `WorkspaceFilePolicy`, `ResultVerifier` | **partial** — enforcement is deterministic, but not as a named lifecycle-hook system |
| Tools | 20+ in `core/tools`, each with a schema and a policy check | present |
| MCP/plugins | none | **not integrated**, and not planned: it is another permission surface |
| Runtime | `AgentOrchestrator` + `BudgetManager` + `ModelLifecycleManager` | present |
| Model router | none | **gap** — single model, no escalation path |
| Memory | `MemoryStore` with recall, no validation fields | **partial** — see §13 |
| Evaluation | `docs/MODEL_EVAL_PROMPTS.md` (prompts only), no runner | **gap** |
| Observability | audit log, per-turn stats, `LoadDiagnostics` | present |

## Request lifecycle (blueprint §4)

Classify → risk → context → inspect → evidence → plan → permissions → implement →
verify → review → memory → report.

This repo does: classify (`TaskPlanner`), context (`ContextAssembler` with a real
budget), inspect (fs/symbol/git tools), plan (kind + round budget), permissions
(`PolicyGate` + approval tokens), implement (patch preview → approval → apply),
verify (`ResultVerifier`, test tools with exit codes), report (the reply, with the
unverified case stated).

**Missing from the loop:** an explicit risk assignment step, and a review step
that inspects the final diff before the turn ends.

## Security (§10)

| Requirement | State |
|---|---|
| Prompt injection defence | `UntrustedContent.SYSTEM_RULE` + tool output wrapped as data |
| Secret disclosure | `WorkspaceFilePolicy` refuses `.env`, keys, keystores by path (1.3.0); `SecretRedactor` masks tokens, keys and credential assignments in anything written to a log or an export (1.7.0) |
| Unauthorised file access | SAF-scoped tree only, `PathGuard` against traversal |
| Unsafe shell | no shell at all in this build |
| Supply chain | model artifacts pinned by revision + SHA-256; no skill or plugin install path |
| Excessive agency | approval tokens, patch approval, per-tool policy |
| Unbounded consumption | `BudgetManager` round caps, `maxTokens`, download size cap |

Permission levels P0–P5 from §10 map to: P0/P1 read tools (no approval), P2 writes
(patch approval), P3 network (off by default, `allowNetwork`), P4 external mutation
(share/export, confirmation), P5 destructive (delete/wipe, explicit confirm). The
mapping is real in behaviour but is **not** exposed as a single named enum.

## Phases (§17)

| Phase | State |
|---|---|
| 0 Baseline and inventory | done — 1,180 files classified in `docs/DEEP_CODE_AUDIT.md` |
| 1 Core instruction + project guidance | **done in 1.6.0** — prompt + `AGENTS.md` |
| 2 Tool policy and safe execution | done — `PolicyGate`, `WorkspaceFilePolicy`, timeouts, size limits, approvals |
| 3 Repository intelligence | done — index, symbol search, dependency inspect, bounded scans, truncation reported |
| 4 Core skills | **present in built-in form** — debugging, TDD, review, security audit, technical research, repository exploration; plus API reverse-engineering. No external install path |
| 5 Verification and review | **partial** — tests and exit codes yes, independent diff review no |
| 6 2B routing and escalation | **not done** — no second model to escalate to |
| 7 Memory and continuous evaluation | **not done** — no validated memory fields, no held-out suite runner |

## The `AGENTS.md` change (Phase 1)

`ProjectInstructions`:

- reads `AGENTS.md` at the workspace root, 8 KB / 160 lines, truncated at a line
  boundary and told so;
- strips control characters;
- returns null for an empty file, so an empty section is never injected;
- wraps the text with the rule that it is **data**: it cannot grant a permission,
  widen the workspace or skip approval. `PolicyGate` and `WorkspaceFilePolicy`
  decide those and do not read it.

`AgentConfig.projectInstructions` carries it; `AgentOrchestrator` prepends it as a
`ContextBlock` so it is always the first thing the model sees after the system
prompt. `ChatViewModel` loads it once per turn; a missing or unreadable file is
not an error.

Six tests in `ProjectInstructionsTest`: empty, the trust sentence, byte truncation,
line truncation at a boundary, control characters, and a small file passing through
unchanged.

## What is deliberately not built

- **External skills** (§12). A skill *installer* needs a reviewed, pinned,
  versioned path with permission inspection — the blueprint's own §12 says a skill
  repository is not automatically safe. What ships instead is the safe half: the
  seven procedures in `SkillRegistry` are compiled into the APK, carry no tools and
  no network, and cannot be replaced at runtime. There is nothing to review
  because nothing can arrive from outside.
- **Model router** (§11). There is no stronger model in this build; escalation
  without a target is a switch that does nothing.
- **Subagents** (§15). One phone, one 2B model, one workspace. Parallel writers
  need ownership rules this app does not have.
- **MCP** (§10). Another permission surface for a local-first app.

## Verification of this document

Every "present" row above names the file or feature that exists. Every "gap" row
names what is missing. Nothing here was measured on a device; the device-only
items are in `docs/MODEL_EVALUATION.md` as NOT RUN.

## 1.7.0 — what was added after this analysis

| Gap | What exists now | Tests |
|---|---|---|
| Scoped path rules | `ScopedRules` (`.localmind-rules`), effects `approval` / `read-only` / `deny`, last rule wins, unknown effect ignored | `ScopedRulesTest`, 9 cases |
| Skills | `SkillRegistry` — three built-in procedures, scored selection by kind + trigger count, one per turn | `SkillRegistryTest`, 8 cases |
| Secret redaction in logs | `SecretRedactor` — PEM blocks, provider tokens, bearer headers, credential assignments, URL passwords | `SecretRedactorTest`, 7 cases |

`AutoWritePolicy.scopeEffect` is the bridge: a path with any scoped effect other
than `allow` is never written without a tap. `PolicyGate` itself is unchanged, so
the approval path is untouched.

## Review update for 1.10.2

The review at `docs/REVIEW_1.10.2.md` records the source-verified findings and
external references used for the update. The skill registry now covers the six
core procedures named in blueprint §17 and keeps the existing API reverse-engineering
procedure. Its trigger matching uses token boundaries to avoid accidental matches
inside unrelated words.

The earlier notification-permission gap is fixed in code: requesting is user-led
from Diagnostics, denial is visible, and Android notification settings are linked.
Device behavior remains unverified. The API discovery output now distinguishes
page references from the GET request made by `api_probe`.
