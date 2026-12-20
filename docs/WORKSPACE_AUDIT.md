# Workspace audit

## The flow, as it exists

`ProjectScreen` (folder button)
→ `ActivityResultContracts.OpenDocumentTree`
→ `ProjectViewModel.onFolderPicked(uri)`
→ `takePersistableUriPermission(READ)`
→ `SettingsRepository.setWorkspace(uri)` (DataStore)
→ `FileStore.root()` (`DocumentFile.fromTreeUri`)
→ `ProjectIndexer.walk` (bounded: 400 files, depth 6)
→ `AgentOrchestrator` → `fs_*` tools.

## Cases

| Case | Behaviour today | Verdict |
|---|---|---|
| A — workspace exists | `root()` returns the tree, tools read it, the prompt now says a folder is granted | works |
| B — no workspace | every tool fails with "No project folder is selected, so no file can be read. Ask the user to open Settings → Project and pick the folder first." The prompt tells the model to say that once and not to ask for a path | **partly fixed** — the message and the prompt are right; the pre-send interception is not implemented (AG-001) |
| C — access revoked | `workspaceState()` returns `UNREADABLE`; the read fails with a message that names revocation and asks for the picker again | **fixed in 1.5.0** |
| D — wrong or empty folder | `ProjectIndexer.walk` returns zero files; the UI shows an empty list with no explanation | **not handled** |

## WS-001 (P1, open) — revoked access reads as "No such file"

`FileStore.root()` checks `canRead()` inside `resolve()` and returns null, which
surfaces as `FileNotFoundException("No such file: X")`. A user who revoked the
folder in system settings sees a lie about their file.

The fix is a three-state check — no workspace / workspace unreadable / file
missing — with a distinct message and a picker action for the middle one. Not
implemented here because it belongs with the Project screen recovery UI, which is
a screen, not a line.

## WS-002 (P2, open) — an empty folder looks like an empty project

Selecting a folder with no files produces an empty index and no explanation of
whether it is empty, the wrong subfolder, or a failed scan. `ProjectIndexer`
already reports `capped`; the UI does not surface it.

## WS-003 (P2, open) — no `.gitignore` support

The built-in ignore list (`.git`, `build`, `.gradle`, `.idea`, `node_modules`,
`dist`, `out`, `target`, `vendor`, `__pycache__`, `.cxx`, `Pods`, `.venv`,
`venv`, `coverage`, `.next`) is the whole policy. A project's own `.gitignore` is
ignored, so `*.log`, `*.tmp` and generated sources are indexed.

Adding a real implementation means nested files, negation, anchoring and
directory patterns — a library or a careful parser, with tests. A hand-written
partial parser advertised as "gitignore support" would be worse than none.

## Chat send flow

`ChatViewModel.send()` clears the input, persists the user message, titles the
conversation and starts the agent — with no workspace preflight. That is correct
for general questions and wrong for project tasks, and it is the reason the model
was the one asking for a folder. The preflight needs the planner to be reliable
first (AG-002).

## What is solid

- Persisted URI permission is taken, so the grant survives process death.
- `PathGuard` rejects traversal and absolute escapes.
- Every tool resolves through `FileStore.resolve()`, which walks only inside the
  granted tree.
- The index is bounded (400 files, depth 6) and reports truncation to its caller.
- `WorkspaceFilePolicy` now guards read, list and search (1.3.0).

## WS-001 and WS-003, as implemented

`FileStore.workspaceState()` returns `NONE`, `UNREADABLE` or `READY`, and every
read raises the matching message: "no folder is selected, pick one" versus "the
folder is no longer readable — access was probably revoked, pick it again".
A revoked grant no longer looks like a missing file.

`GitIgnore` parses the root `.gitignore` with the semantics the format defines:
comments, `!negation` (last rule wins), `dir/`, anchoring on a leading or interior
slash, `*`/`?` that do not cross a slash, and `**` that does. `ProjectIndexer`
loads it once per scan and applies it after the built-in rules. Not supported and
not claimed: nested `.gitignore` files, `.git/info/exclude`, character classes.
