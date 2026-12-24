# Training data, and why the app cannot ingest it

Asked for: give the model the new training data from
`nvidia/SWE-Zero-openhands-trajectories`, for every model in the catalog.

**This cannot be done inside the app, and no code in this repository can do it.**
This document says why, what the dataset actually is, and the exact path that does
work — plus the one thing that helps on-device today.

## What the dataset is

Read from the dataset's own metadata and card:

| | |
|---|---|
| Id | `nvidia/SWE-Zero-openhands-trajectories` |
| Revision | `7b3cd106d00f60918e722d33a1d74bc67072a7ea` |
| Licence | CC-BY-4.0 |
| Size | 64 parquet shards, 12.2 GB, 100K–1M rows |
| Columns | `instance_id`, `repo`, `license`, `trajectory_id`, `trajectory` (role, content, `tool_calls` with `function.name` and `function.arguments`), `model_patch`, `dataset` |

It is a set of **agent trajectories**: what an agent did, step by step, to fix a
repository issue. That makes it a fine-tuning corpus, not something a running
model can read.

## Why the app cannot use it as training data

1. **A GGUF file is frozen weights.** The app loads a quantized artifact; there is
   no path from "here is a dataset" to "the model knows it" except building new
   weights.
2. **Training needs a GPU.** A QLoRA run on a 2B model needs roughly 12–16 GB of
   VRAM and hours; the phone has neither the memory nor the compute, and this
   sandbox has 1.6 GB of RAM and no accelerator.
3. **The dataset is 12.2 GB.** Even a few-shot sample of whole trajectories does
   not fit in a 2,048–8,192 token context beside the user's code.

So any claim that this app "added the dataset" would be false. What exists instead
is below.

## What does help today: two worked examples

`core/agent/.../TrajectoryExamples.kt` injects a compact transcript of this app's
own loop — search, read, preview a patch, run tests, report the exit code — for
edit and execute tasks only. It is about 900 characters, it names only tools that
exist in the registry (a test enforces that), and it is written for this app
rather than sampled from any corpus.

A 2B model copies a pattern it can see far more reliably than it follows a rule it
is told. That is the whole on-device substitute for training, and it is honest
about being one.

## The path that actually uses the dataset

1. **Get a GPU.** Any rented A10/3090/4090 class machine. 12–16 GB VRAM for QLoRA
   on a 2B model.
2. **Take a subset.** 12.2 GB is more than needed; a few thousand trajectories
   filtered to one or two languages is a better first run than the whole set.
3. **Convert to chat format.** Each `trajectory` row becomes a message list:
   `role` → system/user/assistant/tool, `tool_calls` → the tool messages. Keep
   `model_patch` as the final assistant answer.
4. **Fine-tune QLoRA** against the base model the catalog already uses
   (`unsloth/Qwen3.5-2B`), not against the GGUF.
5. **Merge the adapter into the base weights**, then convert to GGUF with the
   llama.cpp revision pinned in this repository (`7b923e60af99239b876f33c192b736623ab573cf`)
   and quantize to Q4_K_M.
6. **Verify the artifact the way the catalog demands**: download it from an
   immutable revision, compute the SHA-256 locally, parse the GGUF header
   (`general.architecture` must be `qwen35`), record the byte size.
7. **Add it to `ModelCatalog`** with the revision, SHA-256, size and licence —
   exactly like the Heretic entry — and never make it the default until a device
   has run it.
8. **Evaluate it** with `docs/MODEL_EVAL_PROMPTS.md` before and after, so the
   change is measured rather than assumed.

Steps 1–5 cannot run here. Steps 6–8 are the ones this repository already does, and
they are the reason a new artifact would be trusted.

## Licence note

The dataset is CC-BY-4.0. A model trained on it inherits an attribution
obligation, and the catalog's `license` field and `docs/MODEL_SELECTION.md` are
where that has to be recorded. Do not ship a derivative artifact labelled
Apache-2.0.

## Applying to "all the models"

The catalog has three entries today: the default 2B, the Heretic 2B and the
optional 4B. Nothing here changes any of them:

- the worked examples apply to **every** model, because they are prompt text, not
  weights;
- fine-tuning is **per artifact**: each one would need its own run, its own
  conversion, its own pinned digest. There is no "add the dataset to the catalog"
  operation, and pretending otherwise is how a model gets shipped with a claim it
  cannot support.
