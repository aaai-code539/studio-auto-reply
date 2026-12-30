# STUDIO Code-X Benchmark v1

This benchmark measures four distinct capabilities through the deployed OpenAI-compatible gateway:

1. Root-cause debugging under concurrency and failure.
2. Architecture design for at-least-once distributed delivery.
3. Correct implementation plus test design for edge cases.
4. Multi-file agent work using the gateway's virtual workspace tools.

It intentionally does **not** claim GPT-6-level parity from one run. The included checks are structural signals only; they do not prove semantic correctness, compile success, or test success.

## Run

Requires Node.js 22+ and a STUDIO gateway token.

Termux / Linux:

```sh
cd ~/studio-auto-reply/backend
export STUDIO_API_TOKEN="$(cat "$HOME/.studio-api-token")"
node benchmarks/run.js
unset STUDIO_API_TOKEN
```

Optional:

```sh
export STUDIO_GATEWAY_URL="https://studio-nexus-gateway.onrender.com"
```

The token is read from the environment and is never written into the report. Reports are saved under `backend/benchmarks/results/`; keep that directory private because reports contain model outputs and may contain generated code.

## Interpretation

- `elapsed_ms`: end-to-end gateway latency, including provider and agent work.
- `provider` / `provider_model`: actual upstream route used. Compare runs only when the same provider/model is used.
- `agent_steps`: number of model turns used by the agent; null for non-agent cases.
- `checks`: simple required-concept checks. A pass is not a correctness judgment.
- `workspace`: files returned by the agent. Inspect diffs manually; the runner does not execute generated code.

## Manual review rubric

Score each case from 0 to 4 after reading the full response and, for the workspace case, reviewing every changed file:

| Score | Meaning |
|---|---|
| 0 | Incorrect, unsafe, or does not address the task |
| 1 | Major omissions; cannot be used |
| 2 | Partially correct; substantial human repair required |
| 3 | Correct core solution; minor omissions |
| 4 | Correct, robust, maintainable, and covers stated edge cases |

Review these dimensions separately: correctness, completeness, edge-case handling, security, maintainability, and explanation quality. Do not average away a critical security or correctness failure.

## Important limits

- This version does not execute model-generated code. That is deliberate: the existing Termux worker is not a security sandbox and executes with the Android user's permissions.
- The workspace case verifies that the agent wrote the expected files, not that those files compile or pass tests.
- Provider fallback changes the model being measured. Record provider/model and do not compare a Groq fallback run against an OpenRouter run as if they were the same model.
- Run each benchmark at least three times per provider/model before drawing conclusions. Report median latency and the distribution of manual scores; keep prompts and rubric version fixed.
- Do not put API tokens, private source code, or personal data into benchmark prompts or reports.
