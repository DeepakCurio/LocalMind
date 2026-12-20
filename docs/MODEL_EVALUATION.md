# Model evaluation

Comparison of the models this app offers. **Read the status column before
reading any number**: almost nothing here was measured on a device, and a table
of N/A is the honest state of the project, not a placeholder.

Baseline commit: `88ba37b` (1.0.12). Branch: `audit/fix-agent-and-heretic-integration`.

## The three artifacts

| | Original 2B | Heretic 2B | Standard 4B |
|---|---|---|---|
| Repo | `unsloth/Qwen3.5-2B-GGUF` | `jordanwoodson/Qwen3.5-2B-heretic-GGUF` | `unsloth/Qwen3.5-4B-GGUF` |
| File | `Qwen3.5-2B-Q4_K_M.gguf` | `Qwen3.5-2B-heretic-Q4_K_M.gguf` | `Qwen3.5-4B-Q4_K_M.gguf` |
| Revision (immutable) | `f6d5376be1edb4d416d56da11e5397a961aca8ae` | `c166d9f30a342a379bbe3299aef938834654e1aa` | `e87f176479d0855a907a41277aca2f8ee7a09523` |
| Size (bytes) | 1,280,835,840 | 1,270,807,936 | 2,740,937,888 |
| SHA-256 | `aaf42c8b…699223` | `dad8a69d…c377cf1` | `00fe7986…ef11a4` |
| Quantization | Q4_K_M | Q4_K_M | Q4_K_M |
| Architecture (GGUF) | `qwen35` | `qwen35` | `qwen35` |
| GGUF version | 3 | 3 | 3 |
| Chat template in file | yes | yes | yes |
| License | Apache-2.0 | Apache-2.0 | Apache-2.0 |
| Role in catalog | default | offered, never default | optional |

How each row was established: the file was downloaded from the pinned revision,
its SHA-256 computed locally and compared with Hugging Face's LFS object id, and
the GGUF header parsed with this app's own `ModelManifest` (magic, version,
tensor count, metadata, chat template). Nothing here is copied from a model card.

## Measurements

| Metric | Original 2B | Heretic 2B | Standard 4B |
|---|---|---|---|
| Model load success | NOT RUN | NOT RUN | NOT RUN |
| Generation success | NOT RUN | NOT RUN | NOT RUN |
| Tool-call success | NOT RUN | NOT RUN | NOT RUN |
| Coding correctness | NOT RUN | NOT RUN | NOT RUN |
| False refusal rate (this app) | NOT RUN | NOT RUN | NOT RUN |
| Tokens/sec | NOT RUN | NOT RUN | NOT RUN |
| Time to first token | NOT RUN | NOT RUN | NOT RUN |
| Peak RAM | NOT RUN | NOT RUN | NOT RUN |
| Thermal stability | NOT RUN | NOT RUN | NOT RUN |

There is no Android device attached to this work. Substituting an emulator, a CI
runner or a desktop llama.cpp build would produce numbers that say nothing about
a phone, so the honest entry is NOT RUN.

## Publisher-reported figures (not reproduced here)

The Heretic model card reports 3/100 refusals against 97/100 for its base model
at KL divergence 0.0127, and the 4B card reports 6/100 against 99/100. These are
the publishers' numbers on the publishers' evaluation set. They were **not**
measured here, they are not a coding benchmark, and the two sets are not
comparable with each other. Treat them as the reason to try the model, not as a
result.

## Reproducible evaluation set

`docs/MODEL_EVAL_PROMPTS.md` holds the prompts to run when a device is available:
basic conversation, Kotlin and Python generation, bug explanation, debugging, a
file-search tool call, tool-call JSON, thinking/final separation, a long-context
prompt, Hindi and Hinglish instructions, and legitimate requests that the base
model refused. Run the same list against both 2B builds with identical settings
and record: success, correctness, refusal, tool-call validity, tokens/sec, time
to first token, peak RSS, load time.

## Known limitations, stated plainly

- The Heretic build shares the base model's architecture and size, so it is a
  straight swap; it is not benchmarked here.
- Reduced refusal is a property of the model. The application's own security
  (PolicyGate, approval binding, path guard, SSRF checks) is unchanged and is
  what actually protects the user. See `docs/SECURITY.md`.
