# Model-call latency

The report was "there is a delay in the model call". This traces where the time
goes, what was fixed, and what needs a device.

## Where the time goes, in order

| Stage | Typical cost on a phone | Visible to the user? |
|---|---|---|
| Model load, first time only | 1–4 s for a 1.3 GB Q4_K_M file | no — this was the first bug |
| Prompt prefill (every turn) | 0.3–4 s, grows with the prompt | no — this was the second |
| First token | after prefill | no |
| Reasoning block (thinking mode) | hundreds of tokens before any answer | only as a blank bubble |
| Tool round | each round repeats prefill + generation | only as "…" |

## Fixed

**1. The model was loaded on the first send, not before it.**
`ChatViewModel.maybeLoadModel()` runs once at start and is idempotent, so the
load happens when the chat opens rather than inside the first send. This was
already in place; it is listed because it is the first thing to check when a
"delay" is reported, and because a failed load silently left the send to retry it.

**2. Nothing was shown during prefill.**
The bubble showed a single ellipsis from send until the first token, so several
seconds of real work looked like a hang. The chat now shows a thinking state with
the agent phase ("Inspecting the project", "Planning · step 2 of 3"), a live
timer, and the last line of reasoning as it arrives. The finished answer's stat
line reports the first-token time, so the number the complaint is about is on
screen.

**3. The system prompt changed every minute.**
`ContextAssembler.systemPrompt` wrote `Today is Monday, 21 December 2026, 14:37`.
The system prompt is the first thing in every request, so a timestamp with minutes
in it makes every request a different prefix: no engine can reuse cached work, and
the whole prompt is re-processed each turn. It is now date-only, which keeps the
prefix stable for a whole day. This is a precondition for the fix below, not the
fix itself.

## Not fixed, and why it needs a device

**The KV cache is cleared before every completion.**
`core/inference/src/main/cpp/llama_jni.cpp` calls `clearMemory(engine->ctx)` at the
top of `completion()`, then prefills the entire prompt in `n_batch` chunks. The
engine therefore throws away everything it computed last turn and re-reads the
whole prompt — with a 4,096-token context that is the largest single cost of a
follow-up message.

The fix is standard: keep the token ids of the last prompt, compute the common
prefix with the new one, drop the KV beyond that point
(`llama_kv_cache_seq_rm`), and prefill only the new suffix. It is not done here
because:

- it changes the native engine, and a wrong sequence-removal leaves the model
  producing garbage rather than failing loudly;
- the pinned llama.cpp revision (`7b923e6`) replaced `llama_decode`/`llama_batch`
  with `llama_process`/`llama_batch_ext_*`, so the cache API has to be read from
  that revision's headers rather than from memory;
- there is no device or emulator in this environment, so a native change could
  not be run even once. A `.so` that is wrong is worse than a `.so` that is slow.

What is needed to finish it: a device, the pinned header's `llama_kv_cache_*`
signatures, and a test that sends two messages and asserts the second turn's
prefill token count is smaller than the first.

## What the user can check on a device

1. Open the app, wait for "ready" in Settings → AI & Model.
2. Send "hi". The thinking panel should appear immediately with a timer, and the
   answer's stat line shows `first 1.4s` and similar.
3. Send a follow-up in the same conversation. The first-token time is the number
   that should drop once the KV cache is reused; today it will be similar to the
   first message, and that is the evidence for the native finding above.
