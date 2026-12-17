# Tools

Each tool declares a stable name, version, JSON schema, permission tier, timeout
and argument-size limit. The model sees name + description + schema in the system
prompt; it calls one by emitting:

```xml
<tool_call>{"name": "fs_read", "arguments": {"path": "app/Main.kt", "start_line": 40, "end_line": 80}}</tool_call>
```

Before anything runs, `ToolCallValidator` checks the arguments against the
schema: unknown keys, missing required keys, wrong JSON types, out-of-range
numbers, enum violations and oversized payloads are all rejected. A rejection
goes back to the model as a correction, never to the user as a crash.

Name matching is forgiving: `fs.read`, `fs-read` and `fs_read` are one tool.

## Project

### `project_info()` — auto read
Detects languages, build files, entry points and file counts with a bounded walk
(ignore rules for `build/`, `.gradle`, `node_modules`, `dist`, `.git`, secrets).

### `symbol_search(query)` — auto read
Regex per language for Kotlin, Java, Python, JS/TS, Rust, Go. Returns
`path:line kind name`. The model reads the file afterwards to confirm.

### `dependency_inspect()` — auto read
Reads the build files and lists declared dependencies.

## Files

### `fs_list(path)` — auto read
### `fs_read(path, start_line?, end_line?, max_bytes?)` — auto read
Line ranges matter: a 4,000-line file should cost 80 lines of context, not 4,000.
PDFs are extracted; binary files are refused with an explanation instead of being
dumped as replacement characters.

### `fs_write(path, content)` — approval write
Whole-file create/overwrite through `AtomicFileWriter`: temp file, digest check,
rename, verify by re-read, previous bytes kept for undo.

### `fs_delete(path)` — high risk
Copies to `filesDir/trash/<id>/payload` + `meta.json`, then deletes. Recoverable
30 days. `.git` is refused.

### `fs_share(path)` — high risk
Copies into the cache, then opens the system share sheet through FileProvider.

### `fs_search(query, root?)` — auto read
Names and contents, capped at 400 files and depth 6, and says when it hit the cap.

## Patches

### `patch_preview(path, diff)` — preview
Parses a unified diff strictly, checks the path, records the base file hash, and
returns a proposal id plus a rendered diff. **Writes nothing.**

### `patch_apply(proposal_id)` — approval write
Requires a one-time token issued after the user approved *that* proposal. Re-reads
the file, compares the hash with the preview, applies atomically, re-reads and
verifies, records rollback bytes. A changed file means a refused apply.

### `undo_patch()` — approval write
Restores the previous contents of the last write.

## Git (read-only)

### `git_status()` — auto read
Branch, HEAD, added/modified/deleted versus the HEAD tree. Reads `.git` directly:
refs, `packed-refs`, loose objects (zlib). If the repository is packed it says so
in a `degraded` note instead of claiming a clean tree.

### `git_diff(path)` — auto read
Unified diff of one file against HEAD, with a line-level LCS diff.

### `git_log(limit)` — auto read
Recent commits with sha, author and first message line.

## Execution

### `build_project(command?)` / `run_tests(command?)` / `lint_project(command?)` — confirm execution
Map the project type to a default command (`./gradlew assembleDebug`,
`npm test`, `cargo test`, `go test ./...`, `python -m pytest`), then run it
through a backend:

- **Termux**: `RUN_COMMAND` with a `PendingIntent` broadcast; waits for the real
  exit code, stdout and stderr, with the job's timeout. Refuses and explains when
  Termux is missing or `allow-external-apps` is off.
- **Local**: `grep`, `find`, `count-lines`, `tree` implemented in Kotlin. No shell.

No backend → `UNAVAILABLE`. Never "passed".

### `test_result_read()` — auto read
Reads the last job result that actually exists.

## Web (network toggle required)

### `web_search(query)` — network read
### `web_open(url, max_chars?)` — network read
### `web_find_in_page(url, pattern)` — network read
### `web_fetch_document(url)` — network read
### `docs_search(query, domain)` — network read

Every response carries source URL and retrieval time. SSRF checks on every hop,
address pinning, size and content-type limits.

## Memory

### `memory_save(key, value)` — auto read
### `memory_recall(query)` — auto read
Facts across sessions, plus BM25 over indexed document chunks.

## Writing a tool

```kotlin
class MyTool(private val dep: Dep) : Tool {
    override val tier = Tier.AUTO_READ
    override val timeoutMs = 20_000L
    override val spec = ToolSpec(
        name = "my_tool",
        description = "One line the model can act on. Say what it returns.",
        schemaJson = Schema.obj(
            "path" to Schema.str("Relative to the workspace root"),
            required = listOf("path"),
        ),
    )
    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        return ToolResult(true, "one line for the card", "text for the model")
    }
}
```

Register it in `AppContainer.registry` and add it to the appropriate set in
`TaskPlanner` so it is only offered for the tasks that need it.
