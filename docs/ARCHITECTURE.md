# Architecture

Five layers, one direction of dependency. The layer above sees the one below
through an interface only, so either end can be replaced.

```
UI          Jetpack Compose: chat, files, web, code, models, settings
Agent       loop · tool registry · policy gate · context assembler · audit
Tool bus    fs.*  web.*  code.*  memory.*   (typed, JSON schema)
Inference   InferenceEngine  ->  llama.cpp (JNI, C++)
Storage     Room · DataStore · filesDir/models · SAF workspace · trash
```

## The engine seam

`core/inference/InferenceEngine.kt` is the whole contract:

```kotlin
interface InferenceEngine {
    suspend fun load(modelPath: String, ctx: Int = 4096, gpuLayers: Int = 99)
    fun chat(messages: List<ChatMessage>, tools: List<ToolSpec>, params: SamplingParams): Flow<Chunk>
    fun stop()
    fun stats(): Stats
    fun free()
}
```

`Chunk` is typed: `Token`, `Reasoning`, `ToolCall`, `Done`, `Failure`. The UI
never parses raw text, and the engine never knows what a screen is.

### Why the native call is synchronous

`NativeLlama.completion()` blocks and pushes token pieces into a Kotlin listener
on the same thread. That is deliberate: a native thread that outlives the call
is the classic way an Android inference app leaks 3 GB and gets killed. Stopping
generation flips an `atomic<bool>` that the native loop checks at the top of
every token.

### Prompt prefill is chunked

`llama_batch_get_one()` cannot set explicit positions, so a 4K prompt fed in
512-token chunks would restart at position 0 and corrupt the KV cache. The JNI
layer builds each batch by hand (`llama_batch_init`, explicit `pos`, `logits`
only on the final token) and clears the cache with whichever clear function the
installed llama.cpp exposes.

### Chat template comes from the GGUF

`llama_model_chat_template(model, nullptr)` then `llama_chat_apply_template()`.
Never a hardcoded ChatML string: an ablated model's refusal direction was
computed against its native template, and a hand-rolled one quietly moves the
model off that distribution.

### Thread pinning

`ThreadPinner` reads `/sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq`,
calls the top 25% "big", and passes both a thread count and a CPU affinity mask
to `loadModel`. The mask is applied with `pthread_setaffinity_np` on the loading
thread *before* the context is created, because llama.cpp spawns its worker
threads there and they inherit the mask. Without this, the little cores join the
pool and every decode step waits for them.

## The loop

`core/agent/AgentLoop.kt`, per round:

1. assemble: system prompt + trimmed history + attached context + the prompt
2. `engine.chat(messages, toolSpecs, params)`
3. stream tokens and reasoning to the UI as they arrive
4. if a `<tool_call>` arrives: `PolicyGate.decide(...)`
5. allow / preview / ask / deny, then run the tool (guarded)
6. append the result wrapped in `<untrusted_content>` and go again

Hard limits: at most `maxRounds` (default 8), then the model is told to answer
with no tools. A 4B model left alone will loop on `fs_list` until the battery
dies.

Tool results are appended as `user` messages containing `<tool_result>`, and the
assistant's call as an `assistant` message containing the raw `<tool_call>`
block. That shape survives every chat template; the `tool` role does not.

### Refusal retry

If a final answer opens with a refusal marker, the turn is re-asked once with a
plainer instruction (`RefusalDetector`). Soft refusals — a warning wrapped
around a real answer — are deliberately not retried; retrying those makes the
answer worse. This is the "0 ms model cost, 1 extra generation" fix from the
blueprint.

## Context budget

4096 tokens total. `ContextAssembler` reserves the answer (up to 700), the system
prompt (~350) and the tool schemas (~600), then splits what is left between
attached context and history. Sacrifice order: context first, then the oldest
history. The system prompt is never dropped — losing it looks like a capability
failure and is actually our bug.

## Storage

- **Room**: conversations, messages (with reasoning and per-turn stats), audit,
  memory, document chunks.
- **DataStore**: every setting, including the SAF tree URI.
- **filesDir/models**: GGUFs, app-private, no permission needed.
- **SAF workspace**: the one folder tree the user granted, accessed only through
  `FileStore` and only after `PathGuard`.
- **filesDir/trash**: deleted files as `payload` + `meta.json`, purged after 30
  days.

## Retrieval

Document chunks are ranked with BM25 (`core/data/.../memory/Bm25.kt`) rather
than model embeddings. On a 4B model in a 4K window the difference is small for
the questions people actually ask ("where is the GST number"), and BM25 costs no
extra forward pass and no extra RAM. `MemoryRepository.searchDocuments` is the
only function to replace when embeddings arrive.

## What is deliberately missing

- No cloud, no telemetry, no crash reporter, no account.
- No project-wide refactor mode: one file, one diff, preview, apply.
- No `MANAGE_EXTERNAL_STORAGE`: SAF only, so the Play policy question never
  arises.
