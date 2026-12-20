# Model selection

## The one model

**Qwen3.5-2B, GGUF Q4_K_M** (1,280,835,840 bytes). One model, one download, one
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
| Qwen3.5-2B Q4_K_M | main local agent | shipped, pinned |
| Qwen3.5-4B Q4_K_M | higher quality, needs RAM | offered, pinned, never default |
| Qwen3.5-0.8B Instruct Q4 | low-memory fallback | add only after a benchmark |
| Qwen2.5-Coder-1.5B Instruct Q4 | coding comparison | benchmark, do not load alongside |
| Heretic / abliterated variants | experiment | not shipped |

One model loaded at a time. A second download is allowed; a second *loaded* model
is not.

## Where the artifact comes from

Both shipped entries point at `unsloth/*-GGUF`, the community GGUF build of the
official `Qwen/Qwen3.5-*` weights. The Qwen organisation does not publish a GGUF
repository for 3.5, so `Qwen/Qwen3.5-2B-GGUF` is not a valid source and a
download from it answers 401.

Each entry records:

| Field | Value for the recommended model | How it was checked |
|---|---|---|
| `fileName` | `Qwen3.5-2B-Q4_K_M.gguf` | the repository's file listing |
| `sizeBytes` | `1_280_835_840` | the file was downloaded in full and measured |
| `sha256` | `aaf42c8b…699223` | Hugging Face's LFS digest, matched by hashing the whole file locally |
| `revision` | `f6d5376be1edb4d416d56da11e5397a961aca8ae` | the repository's commit sha, not a branch |
| `architecture` | `qwen35` | `general.architecture` read out of that file's GGUF header |

`qwen35` and not `qwen3`: the pinned llama.cpp maps `LLM_ARCH_QWEN35` to
`"qwen35"`, and an entry that claimed `qwen3` was rejected by the architecture
gate on every correctly downloaded copy.

`ModelArtifactTest` re-checks all of this against a real file:

```bash
./gradlew :core:data:testDebugUnitTest --tests '*ModelArtifactTest*' \
  -Dlocalmind.modelFile=/path/to/Qwen3.5-2B-Q4_K_M.gguf
```

It skips when the property is absent, so a skip is never a pass.

## Checksums

`ModelEntry.sha256` is `null` only for entries that have not been verified. A
null digest is never treated as fine:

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

## Qwen3.5-2B Heretic (offered, never the default)

| | |
|---|---|
| Repo | `jordanwoodson/Qwen3.5-2B-heretic-GGUF` |
| Revision | `c166d9f30a342a379bbe3299aef938834654e1aa` |
| File | `Qwen3.5-2B-heretic-Q4_K_M.gguf` |
| Size | 1,270,807,936 bytes |
| SHA-256 | `dad8a69dddcd64f2221dd06ae5c46baceb31ed9bd0dec330306d77762c377cf1` |
| Architecture | `qwen35` (GGUF v3, chat template present) |
| License | Apache-2.0 |

Verified the same way as the default model: downloaded from the pinned revision,
hashed locally, header parsed. It is a reduced-refusal rebuild of the same base
model at the same size, so it is a straight swap and costs nothing to ignore.

The publisher reports 3/100 refusals against 97/100 for its base model. Those are
the publisher's numbers, not measured here. See `docs/MODEL_EVALUATION.md`.

Reduced model refusals do not change application security: `PolicyGate`, approval
binding, the path guard and the SSRF checks are unchanged and are what actually
protect the user.
