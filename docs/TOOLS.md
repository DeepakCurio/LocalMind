# Tools

Every tool is a typed object: a name, a one-line description, a JSON schema for
its arguments, a policy tier and a `run` function. The model sees the name,
description and schema in its system prompt (`ToolPrompt`), and calls one by
emitting:

```xml
<tool_call>{"name": "fs_read", "arguments": {"path": "notes/q3.md"}}</tool_call>
```

`ChatStreamParser` turns that back into a `Chunk.ToolCall`. Name matching is
forgiving: `fs.read`, `fs-read` and `fs_read` are the same tool.

## Tiers

| Tier | Behaviour |
|---|---|
| `AUTO` | runs immediately |
| `AUTO_WITH_UNDO` | runs immediately, previous bytes kept for a 5 s undo |
| `PREVIEW` | a diff is shown; nothing is written until you tap Apply |
| `CONFIRM` | asks every time, unless you switch the question off in Settings |
| `BLOCKED` | never runs, at any setting |

## The registry

### `fs_list(path)` — auto
Folder contents with sizes. Empty string means the workspace root.

### `fs_read(path, max_bytes=200000)` — auto
Text, and PDF through PDFBox. Binary files are refused with an explanation
rather than dumped as replacement characters: a 4B model will hallucinate a
summary of mojibake and the user will believe it.

### `fs_write(path, content, mode=write)` — auto + undo
Creates parents, overwrites or appends. The previous bytes are recorded in
`UndoStore` before the write, so "Undo" restores the file rather than deleting
it.

### `fs_delete(path)` — confirm
Copies the bytes to `filesDir/trash/<id>/payload`, writes `meta.json`, then
deletes. Recoverable for 30 days; purged on app start after that.

### `fs_share(path)` — confirm
Copies into the cache, then opens the system share sheet through a FileProvider.
Nothing is sent by the app itself.

### `fs_search(query, root="")` — auto
Walks names and file contents, capped at 400 files and depth 6, and says so when
it hits the cap.

### `web_search(query)` — auto
DuckDuckGo's HTML endpoint (configurable in `AppSettings.searchEndpoint`),
parsed with jsoup. Six results, title + URL + snippet.

### `web_open(url, max_chars=8000)` — auto
Fetches, then `Readability` strips scripts, nav, footers and forms and keeps the
densest prose subtree. Blocks localhost, link-local and private ranges so a page
cannot probe your network.

### `web_screenshot(url)` — auto
Renders off-screen in a WebView and saves a PNG to the cache for the vision
model. Needs the `mmproj` projector installed.

### `code_apply(path, diff)` — preview
Unified diff on a single file. Matching is exact, then whitespace-insensitive,
then trimmed, because a 4B model's context lines drift. Hunk counts in `@@`
headers are ignored in favour of the `+`/`-`/space prefixes. Anything that cannot
be placed exactly is refused — a half-applied patch is worse than a rejected
one.

### `code_run(cmd)` — confirm
Hands the command to Termux via `com.termux.RUN_COMMAND`. The app never executes
anything itself; without Termux this returns a message saying so.

### `memory_save(key, value)` / `memory_recall(query)` — auto
Facts that survive a conversation, injected into the system prompt as a short
list. `memory_recall` also searches indexed document chunks with BM25.

## Writing a new tool

```kotlin
class MyTool(private val dep: Something) : Tool {
    override val tier = Tier.AUTO
    override val spec = ToolSpec(
        name = "my_tool",
        description = "One line the model can act on. Say what it returns.",
        schemaJson = Schema.obj(
            "path" to Schema.str("Relative to the approved root"),
            required = listOf("path"),
        ),
    )
    override suspend fun run(args: JsonObject): ToolResult {
        val path = Args.requiredString(args, "path")
        return ToolResult(ok = true, summary = "one line for the card", content = "text for the model")
    }
}
```

Then register it in `AppContainer.registry`. Keep descriptions short — they come
out of the 4096-token budget — and throw `ToolUnavailableException` when a
permission is missing; the loop turns that into a message for the model instead
of a crash.
