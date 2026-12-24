# Model licenses and provenance

This document records model artifacts the application offers. A model is not
licensed by this application's Apache-2.0 license. Each artifact remains subject
to the license and terms attached to its exact upstream repository revision.

## Distribution policy

- The application downloads model files from their upstream publishers or
  designated upstream artifact repositories.
- This project does not mirror or rehost model weights as part of its release
  process.
- A GGUF conversion or quantization does not, by itself, replace the base
  model's license or remove attribution obligations.
- Before adding or changing a catalog entry, verify the license at the exact
  pinned repository revision, the publisher's terms, redistribution status,
  source URL, revision, file size, and SHA-256.
- Do not infer a license from a model name, file extension, README badge, or
  another quantization's license.
- If a license cannot be verified, do not ship the entry as an approved model.

## Catalog entries currently documented

The following values are transcribed from the repository's model-selection
documentation. They are not a substitute for rechecking the upstream revision
before a public release.

### Qwen3.5-2B Q4_K_M

| Field | Recorded value |
|---|---|
| Base model publisher | Qwen |
| GGUF repository | `unsloth/Qwen3.5-2B-GGUF` |
| Pinned revision | `f6d5376be1edb4d416d56da11e5397a961aca8ae` |
| Artifact | `Qwen3.5-2B-Q4_K_M.gguf` |
| Size | 1,280,835,840 bytes |
| SHA-256 | `aaf42c8b…699223` (abbreviated in current project documentation) |
| License | **Apache-2.0**, read from the repository's own metadata at this revision (verified 2026-12-21) |
| Source record | `docs/MODEL_SELECTION.md` and `ModelCatalog.kt` |
| Base model | `Qwen/Qwen3.5-2B` |

**Release blocker:** the complete SHA-256 and exact-revision license text must
be recorded in the model catalog and this document. The abbreviated digest
above is not sufficient for integrity verification.

### Qwen3.5-2B Heretic Q4_K_M

| Field | Recorded value |
|---|---|
| Repository | `jordanwoodson/Qwen3.5-2B-heretic-GGUF` |
| Pinned revision | `c166d9f30a342a379bbe3299aef938834654e1aa` |
| Artifact | `Qwen3.5-2B-heretic-Q4_K_M.gguf` |
| Size | 1,270,807,936 bytes |
| SHA-256 | `dad8a69dddcd64f2221dd06ae5c46baceb31ed9bd0dec330306d77762c377cf1` |
| License | Apache-2.0, as recorded in `docs/MODEL_SELECTION.md`; recheck exact revision before release |
| Status | Offered as an optional experiment, never the default |

## Required record for every model

Each model catalog change must record:

1. Base model name and original publisher.
2. Artifact repository and publisher/maintainer.
3. Immutable repository revision or commit.
4. Exact file name, byte size, and full SHA-256.
5. License identifier and a copy/link to the license at that revision.
6. Any additional acceptable-use, attribution, or redistribution terms.
7. Conversion/quantization provenance and any known modifications.
8. Whether the artifact is downloaded from upstream or redistributed.
9. Date and method of verification.

## User-facing attribution

The app's open-source notices should distinguish application dependencies from
model artifacts. Model attribution should identify the upstream model and
artifact publisher without implying that either endorses this app.

## Maintainer checklist

- [ ] Inspect the exact pinned revision, not the default branch.
- [ ] Read the license file and model card at that revision.
- [ ] Confirm that the selected artifact is covered by the stated terms.
- [ ] Record complete SHA-256 and exact file size.
- [ ] Confirm download URL is HTTPS and pinned to an immutable revision.
- [ ] Confirm the app's displayed attribution matches the artifact source.
- [ ] Re-run model artifact and download verification tests.

## Verification, 2026-12-21

The licence of each catalog entry was read from the publisher's own repository
metadata at the revision the catalog pins, not from a badge or a name:

| Entry | Repository | Revision | Licence reported upstream |
|---|---|---|---|
| Qwen3.5-2B | `unsloth/Qwen3.5-2B-GGUF` | `f6d5376be1ed` | `apache-2.0` |
| Qwen3.5-4B | `unsloth/Qwen3.5-4B-GGUF` | `e87f176479d0` | `apache-2.0` |
| Qwen3.5-2B Heretic | `jordanwoodson/Qwen3.5-2B-heretic-GGUF` | `c166d9f30a34` | `apache-2.0` |

Two things this does not establish:

- **Redistribution terms of the base weights.** The GGUF repositories report
  Apache-2.0; the base models are `Qwen/Qwen3.5-2B` and `Qwen/Qwen3.5-4B`, and the
  app never redistributes weights — it downloads them from the publisher. If that
  ever changes, the base model's own terms apply and must be checked separately.
- **The dataset question.** `nvidia/SWE-Zero-openhands-trajectories` (CC-BY-4.0) is
  discussed in `docs/MODEL_TRAINING.md`. No artifact in this catalog is trained on
  it, so no attribution obligation from it attaches to what ships today.
