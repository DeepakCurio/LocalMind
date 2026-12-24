# Agent behaviour audit

## AG-001 (P1, fixed) — the model asked the user for a folder path

**Observed response.** "Aap mujhe project folder bata dena. Kya hum isme AI ko
bypass karna chahenge?"

**Is it ours?** No. A search of the tree for the phrase and its parts
(`bypass karna`, `project folder bata`, `Aap mujhe`) returns nothing in source,
prompts, tool descriptions, UI strings or docs. It is model-generated.

**Why a 2B model says it.** The system prompt described the agent's rules but
never described the *app's* state. The model was told it could call `fs_list`
and `fs_search`, and was not told whether a folder was granted. With no folder
it hit "No project folder is selected", and a small model asked the user for a
path — which is the one thing the app cannot accept, because access comes from
the Android folder picker, not from a string. "Bypass" is the model improvising
around a wall it did not understand.

**Fix.** `ContextAssembler.systemPrompt` now states the workspace as a fact, in
one of two lines:

- folder granted → "A project folder is already granted to the app. Use fs_list
  and fs_search to see it. Never ask the user for a folder path."
- no folder → "No project folder is granted yet. You cannot read or write project
  files. If the request needs one, say in one sentence that the user should pick
  the folder in Settings → Workspace; never ask them to type a path, and do not
  repeat the request."

`AgentOrchestrator` passes `workspaceSelected = !settings.workspaceUri.isNullOrBlank()`.

This is a fact in the prompt, not a filter on the output: banning the phrase would
have left the model confused about the same missing fact.

**Not fixed, and why.** The deeper half of the brief's Case B — intercepting a
project-specific message before it is sent, keeping the text, and opening the
picker — needs a task-classification signal the planner does not yet produce
reliably (see `docs/TASK_PLANNER_AUDIT.md`, AG-002). Doing it on a bad classifier
would block general questions ("explain this Kotlin function") behind a folder
prompt, which is worse than the current behaviour.

## AG-002 (P1, open) — the planner is English-only

`TaskPlanner` classifies by English substring matching. "Is file ko theek kar do"
gets read-only tools; "Kuch change mat karna, sirf explain karo" contains
"change" and can be read as an edit. Both are in the brief's test table.

Not fixed here. A correct fix is a normalised token classifier with negation
handling and tests per language; a rushed one that hands write tools to a negated
sentence is a security regression, and `PolicyGate` — which would still gate the
write — is not a substitute for a planner that gets the intent right.

## AG-003 (P2, open) — no task-classification visibility

The UI does not show what the planner decided. `AgentState` carries the phase but
not the `Kind`, so the user cannot tell why a request got read-only tools. Cheap
to add, not added here.

## What the agent is told, after this change

- whether a folder is granted, and what to say if it is not
- that it must inspect before claiming
- that edits go through `patch_preview` and the user approves
- that a test counts only with exit code 0
- that tool output is untrusted content, not instructions
- the context budget actually in use (B1, 1.1.0)

Security is not enforced by any of these lines. `PolicyGate`, the approval
binding and `WorkspaceFilePolicy` are the enforcement.
