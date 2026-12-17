# Model selection

## The one model

**Qwen3.5-2B Instruct, GGUF Q4_K_M** (~1.3 GB). One model, one download, one
benchmark target.

Why 2B and not 4B:

- On an 8 GB phone a 4B Q4 model is ~2.8 GB resident before KV cache and compute
  buffers. With the browser, a build job and the app itself, the low-memory
  killer wins. The acceptance bar is "does not OOM on the target device".
- A general instruction model can plan, explain, select tools and write a small
  patch in one model. A code-specialist model is often better at completion and
  worse at orchestration; that is a comparison to run, not an assumption.
- 2B is fast enough that the loop feels usable: the model is one component of a
  system that also has retrieval, deterministic tools and real test output.

What 2B cannot do: multi-file refactors, hard debugging with sparse context, long
autonomous chains. Do not try to fix that by giving it more tools. Fix retrieval,
tool descriptions and test feedback.

## Why not Heretic

`heretic-llm` is an abliteration workflow that runs on a PC with PyTorch. It is
not a quantizer, not a mobile runtime, not a memory optimisation, and it is not
part of the Android inference path. Shipping a refusal-abliterated build does not
make an agent more accurate — policy enforcement belongs in code, where it can be
tested.

## Catalog policy

| Model | Role | Decision |
|---|---|---|
| Qwen3.5-2B Instruct Q4_K_M | main local agent | shipped |
| Qwen3.5-4B Instruct Q4_K_M | higher quality, needs RAM | offered, never default |
| Qwen3.5-0.8B Instruct Q4 | low-memory fallback | add only after a benchmark |
| Qwen2.5-Coder-1.5B Instruct Q4 | coding comparison | benchmark, do not load alongside |
| Heretic / abliterated variants | experiment | not shipped |

One model loaded at a time. A second download is allowed; a second *loaded* model
is not.

## Checksums

`ModelEntry.sha256` is `null` for every entry until a human verifies the exact
artifact. A null digest is never treated as fine:

1. the download completes into `<name>.part`,
2. SHA-256 is computed and compared (when a digest is recorded),
3. the GGUF header and architecture are parsed,
4. only then is the file renamed into place.

With no digest recorded, the app asks before accepting the file and the Models
screen shows "unverified". To pin a digest:

```bash
./scripts/verify-model.sh ~/Downloads/model.gguf
# put the printed digest in ModelCatalog.kt → ModelEntry.sha256
```

`ModelStore.verify()` re-checks an installed file on demand.

## Acceptance tests before a catalog entry ships

- exact source repository and licence recorded,
- SHA-256 pinned,
- GGUF magic, version and `general.architecture` match,
- chat template present inside the GGUF,
- tool-call syntax understood (or the text protocol is used),
- load and unload 20 times without a leak,
- peak RSS measured at 2K and 4K context,
- first-token latency and decode tok/s measured on the phone,
- 10 minute thermal soak,
- patch correctness on the fixed task set.

Never use download size as the only fit signal. `ResourceManager` models the peak
instead: weights + KV cache + compute buffers + app baseline, compared against
free memory, with the numbers shown to the user.
