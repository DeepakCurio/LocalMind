# Architecture

Five layers, one direction of dependency.

```
UI          Compose: chat · project · changes · browser · jobs · models · settings
Agent       orchestrator · state machine · budgets · validator · policy gate · verifier
Tool bus    filesystem · project · git · execution · browser · memory
Inference   InferenceEngine → ModelLifecycleManager → llama.cpp (JNI)
Storage     Room · DataStore · filesDir/models · SAF workspace · trash
```

## The engine seam

`core/inference/InferenceEngine.kt`:

```kotlin
interface InferenceEngine {
    val isLoaded: Boolean
    val engineState: StateFlow<EngineState>
    suspend fun load(modelPath: String, ctx: Int = 2048, gpuLayers: Int = 0)
    fun chat(messages: List<ChatMessage>, tools: List<ToolSpec>, params: SamplingParams): Flow<Chunk>
    fun stop()
    suspend fun unload()
    fun stats(): Stats
    fun countTokens(text: String): Int
    fun describe(): String
}
```

Vision is deliberately absent: there is no image input, so nothing above this
line can pretend there is.

## Native lifecycle

### One owner for the model

`ModelRuntime` (`core/inference/ModelRuntime.kt`) is the only thing that decides
what the model is doing. Both the Models screen and the Chat screen call
`ModelRuntime.load`; neither calls the engine directly, and
`settings.activeModelFile` is a *preference*, never proof that native inference
is ready.

States: `NOT_INSTALLED`, `DOWNLOADING`, `VERIFYING`, `INSTALLED`, `LOADING`,
`LOADED`, `LOAD_FAILED`, `UNLOADING`, `DELETED`.

Guarantees, each covered by `ModelRuntimeTest`:

- one load at a time; a second caller waits and then sees the result
- `load` is idempotent — asking for the model that is already loaded with the
  same context and GPU layers returns `AlreadyLoaded` and does not unload and
  reload it
- a finished download installs the file (`INSTALLED`) and loads nothing
- a failure never throws: it sets `LOAD_FAILED` with a reason and a
  `LoadDiagnostics` record (path, size, digest status, architecture, context,
  GPU layers, free RAM, backend availability, duration)
- deleting a model that is not loaded leaves the loaded one alone
- startup reconciliation reports what is on disk and never downloads

`ModelLifecycleManager` sits below it and owns the native handle. Rules enforced
there, not by convention:

- one model at a time — `load` unloads the previous one first
- `unload` cancels generation, then waits for the native side to confirm
- load and unload never interleave (a `Mutex` serialises them)
- a failed load leaves the manager in `FAILED` with the reason

Inside the JNI layer (`core/inference/src/main/cpp/`):

- **Handles are registry ids, not pointers.** `HandleRegistry` returns a
  `shared_ptr`, so an in-flight completion keeps the engine alive even if the UI
  unloads concurrently. A stale handle is a lookup miss, never a use-after-free.
- **Unload waits.** `unloadModel` marks the engine closing, sets the abort flag
  and waits up to 5 s for `generating` to clear.
- **Cancellation reaches the decoder.** `llama_context_params.abort_callback` is
  wired to the engine's stop flag, so a long prefill stops inside llama.cpp
  rather than at the next token.
- **No freed pointers are logged.** The model path is copied into owned memory
  before the JNI string is released. (The previous version logged the released
  pointer.)
- **Chunked prefill with explicit positions.** `llama_batch_ext_*` is used
  directly; `llama_batch_get_one` cannot set positions and would corrupt the KV
  cache for a 2K prompt fed in 512-token batches.
- **UTF-8 safe streaming.** A token piece can split a codepoint (Devanagari,
  emoji); the incomplete tail is held back until the rest arrives.

Engine: llama.cpp **v1.2.0**, commit `7b923e60af99239b876f33c192b736623ab573cf`,
pinned by `scripts/fetch-llama-cpp.sh`. That version uses `llama_process` /
`llama_batch_ext_*` and has no `use_mmap` in `llama_model_params`; upgrading is a
deliberate change with a JNI review.

## The loop

`AgentOrchestrator`, with an explicit state machine:

```
IDLE → UNDERSTAND → INSPECT → PLAN → AWAIT_APPROVAL → EXECUTE → VERIFY → COMPLETE
failure: NEEDS_CLARIFICATION · BLOCKED_BY_PERMISSION · TOOL_ERROR
         MODEL_ERROR · CANCELLED · BUDGET_EXCEEDED · ROLLBACK_REQUIRED
```

Per round:

1. assemble: system prompt + trimmed history + attached context + the prompt
2. `engine.chat(messages, toolSpecs, params)`
3. stream tokens and reasoning to the UI
4. on a `<tool_call>`: validate against the tool's schema, then ask the gate
5. allow / ask / deny, then run with the tool's timeout
6. append the result wrapped in `<untrusted_content>`, go again

Budgets: 6 rounds for an ordinary task, 10 for an edit task, 2 retries per
failing call, an 8 minute deadline, and a cap on total tool output. After the
last round the model is told to answer with no tools.

`TaskPlanner` decides the round budget and the tool scope from the request
(explain / search / research / execute / edit) — deterministic, in code, not a
model decision.

### Patch flow

```
model → patch_preview(path, diff)      tier PREVIEW, writes nothing
      → ProposalStore (id, baseHash)
      → UI shows the diff
      → user approves
      → orchestrator issues a one-time ApprovalToken
          bound to: tool, args hash, path, base file hash
      → patch_apply(proposal_id)
      → PatchEngine re-checks the file hash, writes atomically,
        re-reads and verifies, records rollback bytes
```

The model cannot call the write path itself: without a token, `patch_apply`
returns a permission error.

## Context budget

2K default, 4K only after a device benchmark. `ContextAssembler` reserves the
answer, measures the **actual** serialized tool schemas, and uses the model's own
tokenizer when one is loaded (pessimistic byte-based estimate otherwise). The
system prompt is never dropped. Sacrifice order: attached context, then oldest
history.

## Storage

- Room: conversations, messages, audit, memory, document chunks.
- DataStore: settings, including the SAF tree URI.
- `filesDir/models`: GGUFs, app-private, checksum-verified on install.
- SAF workspace: one tree, reached only through `FileStore` after `PathGuard`.
- `filesDir/trash`: deleted files as `payload` + `meta.json`, purged after 30 days.

## Retrieval

Document chunks are ranked with BM25 rather than model embeddings: no extra
forward pass, no extra RAM, and on a 2K window the difference is small for
"where is X" questions. `MemoryRepository.searchDocuments` is the single function
to replace when embeddings arrive.
