# File security audit

Scope: what the file tools can reach, and what stops them.

## SEC-001 (P0, fixed) — secret files were readable by path

**Where.** `core/data/src/main/java/dev/localmind/data/files/FileStore.kt` (`read`),
`core/tools/src/main/java/dev/localmind/tools/filesystem/FsTools.kt` (`fs_read`).

**What the code did.** `ProjectIndexer` carried `secretPatterns` (`.env`, `id_rsa`,
`keystore`, `.jks`, `.p12`, `credentials`, `secrets`, `.npmrc`, `.netrc`,
`google-services.json`) and used them to keep those files out of the **index**.
`fs_read` never consulted them: it called `FileStore.read(path, maxBytes)`, which
resolved the path inside the granted tree and opened it. A model that was told
"the index hides `.env`" could still ask for `.env` and get the contents.

**Why it happened.** Two rules in two places. The indexer filtered what it
*listed*; the tools read what they were *given*. Hiding a file from a listing is
not protecting the file.

**Fix.** `core/data/src/main/java/dev/localmind/data/files/WorkspaceFilePolicy.kt`
is now the single classifier — `ALLOWED`, `IGNORED`, `SECRET` — and `FileStore` is
the single choke point that every file tool already goes through:

| Entry point | Used by | Now |
|---|---|---|
| `read(path, maxBytes)` | `fs_read`, patch engine, share | throws `IOException(refusal)` for a secret path |
| `readLines(...)` | `fs_read` with a range | goes through `read` |
| `list(path)` | `fs_list` | returns nothing for a hidden directory, filters hidden children |
| `search(root, query)` | `fs_search`, symbol search | skips hidden and secret paths in the walk |

**Classification is by exact name and suffix, not substring**, so `KeyboardInput.kt`,
`monkey.py`, `docs/keys.md` and `KeyStoreHelper.kt` are still readable. Only
`.env`, `.env.*`, `id_rsa`, `id_ed25519`, `*.jks`, `*.p12`, `*.keystore`, `*.pem`,
`*.key`, `credentials.json`, `google-services.json`, `.npmrc`, `.netrc`,
`secrets.properties`, `keystore.properties` are refused.

**The refusal message** names the file and says the contents are not given to the
model; it does not echo anything from the file.

**Tests.** `core/data/src/test/java/dev/localmind/data/WorkspaceFilePolicyTest.kt`
— 6 cases: env at root and nested, key material, lookalike names that must stay
allowed, generated directories hidden but not secret, `local.properties`, and the
refusal wording.

## SEC-002 (P1, fixed) — search returned snippets of secrets

`FileStore.search` walked the tree and matched both names and file contents.
A match on `.env` returned a `FileEntry`, and the caller then read it — which is
now refused, but the hit itself is a signal. The walk now skips any path the
policy calls hidden, so a secret cannot appear in results at all.

## What is unchanged, deliberately

- Workspace boundary: `resolve()` still walks only inside the granted tree.
- Path traversal: `PathGuard.segments` still rejects `..` and absolute escapes.
- `.git` protection: still ignored for listing and search.
- Patch approval, stale-patch hashing and undo: untouched.
- `PolicyGate` remains the authority on whether an operation may run at all; this
  policy decides what a permitted read may return.

## Not verified

- No device: the SAF provider behaviour is exercised only through the JVM-side
  policy tests. `FileStore` needs a granted tree, which needs a device.
- Content-based secrets (a key pasted into `notes.txt`) are **not** detected. The
  policy is path-based on purpose: a content scanner on a 2B model's context is a
  false-positive factory, and a false positive that hides `config.kt` is worse
  than the risk it removes. Recorded as a known limitation.
- `.gitignore` support: not implemented. The built-in ignore list is the whole
  policy. See `docs/WORKSPACE_AUDIT.md`.
