# STUDIO Model Gateway

A Node.js OpenAI-compatible API gateway for STUDIO Nexus-99 and Studio Code-X. It lives in the existing `studio-auto-reply` repository under `backend/`; it is not a new model-training repository and does not change Android notification or RemoteInput behavior.

## Runtime

- Node.js 22 or newer (built-in `fetch`, AbortController, and test runner).
- No runtime npm dependencies.
- HTTPS must terminate at the deployment platform or a trusted reverse proxy.

## Local setup

1. Copy `.env.example` to `.env` in this directory.
2. Set `STUDIO_API_TOKEN` to a long random secret.
3. Set `GROQ_API_KEY` for Nexus-99.
4. Set `OPENROUTER_API_KEY` and `OPENROUTER_MODEL` for Code-X. Set `OPENROUTER_FALLBACK_MODEL=openrouter/free` for Nexus-99; this keeps the Nexus fallback independent from Code-X's primary model.
5. Export those variables in the shell or load them with your deployment's secret manager. The server does not read `.env` files automatically.

Run:

```sh
npm test
npm start
```

## API

`GET /health` returns a minimal liveness response.

`POST /v1/chat/completions` uses an OpenAI-compatible request shape:

```json
{
  "model": "Studio Nexus-99",
  "task_mode": "auto",
  "messages": [
    { "role": "user", "content": "Explain this function." }
  ],
  "temperature": 0.35,
  "max_completion_tokens": 4096
}
```

Send `Authorization: Bearer YOUR_STUDIO_API_TOKEN`.

For a KakaoTalk MessengerBot/OpenAI-compatible client, use:

- Base URL: `https://studio-nexus-gateway.onrender.com/v1`
- Chat endpoint: `https://studio-nexus-gateway.onrender.com/v1/chat/completions`
- API key: the client token stored as Render's `STUDIO_API_TOKEN` (the local copy may be read from `$HOME/.studio-api-token`)
- Model: `Studio Nexus-99`
- Streaming: `false` for this gateway version

Do not place `GROQ_API_KEY` or `OPENROUTER_API_KEY` in the Android app or MessengerBot script; only the STUDIO client token belongs in the client.

Supported model IDs (case-insensitive; spaces, underscores, and hyphens are normalized):

| Display model | Canonical ID | Primary | Fallback |
|---|---|---|---|
| `Studio Nexus-99` | `studio-nexus-99` | Automatic: Groq for reasoning/debate; OpenRouter Code-X route for coding | Route-specific fallback |
| `Studio Code-X` | `studio-code-x` | Configured OpenRouter model | Groq |

`GET /v1/models` returns both display model IDs and requires the same Bearer token. The gateway accepts both display names and canonical IDs in `POST /v1/chat/completions`.

Nexus-99 is a server-side model profile and API alias, not a separately pretrained STUDIO checkpoint. The public model name stays `Studio Nexus-99`, but the gateway automatically routes coding requests through the configured Code-X OpenRouter primary and routes debate/general reasoning through Groq GPT-OSS 120B. This gives one MessengerBot model ID access to both existing provider paths without duplicating API keys or changing the client model name.

Set optional `task_mode` to `auto`, `coding`, `debate`, or `general`; it defaults to `auto`. Automatic mode looks at recent user messages for code/runtime/debugging markers, then debate markers. Use an explicit mode when the request is ambiguous. The Nexus system prompt remains active for both provider routes. It enforces Rhino ES5 constraints when MessengerBotR v41/API2 is named. Client-supplied system messages are preserved as lower-priority user context so bot-specific instructions are not silently discarded.

Code-X and Nexus-99 coding requests use the exact `OPENROUTER_MODEL` configured by the operator, with Groq as fallback. Nexus-99 debate/general requests use Groq GPT-OSS 120B with `reasoning_effort=high`, then the configured `OPENROUTER_FALLBACK_MODEL` (which may be OpenRouter's `openrouter/free` router). Free endpoints still have availability and rate limits and may return HTTP 429. Groq GPT-OSS requests set `include_reasoning=false`; the adapter maps `max_tokens` to `max_completion_tokens` and does not combine `include_reasoning` with `reasoning_format`, because Groq documents those controls as mutually exclusive. Code-route Groq fallback uses medium reasoning effort. Agent requests additionally use JSON object mode. Fallback occurs only for network/time-out failures and transient HTTP statuses (408, 409, 425, 429, 5xx). Authentication and validation failures are not retried.

The response's `_studio` object reports the selected `task_mode`, `provider_route`, actual `provider`, and actual `provider_model`. This matters because a fallback provider may be a different underlying model.

## Operational safeguards

- Provider keys and the STUDIO client token remain server-side.
- Default output budget is 4096 tokens (maximum 8192); clients may use either `max_tokens` or `max_completion_tokens`.
- Request bodies and message content are not logged.
- Body size, message count, message length, timeout, and per-process IP rate limits are bounded.
- Upstream error bodies are not returned to clients.
- Usage is passed through only when the provider reports it. A missing usage field is not estimated or fabricated.
- The in-memory rate limiter is per process; use a shared store or gateway-level rate limiter before running multiple replicas.
- Configure CORS only for known browser origins. Native Android clients do not require CORS.
- Nexus-99 agent mode has a bounded orchestration loop with an allowlisted calculator and static code-pattern checks. Code-X can additionally receive a bounded in-memory virtual workspace (`workspace` object) and use `workspace_list`, `workspace_read`, and `workspace_write` tools to inspect and revise supplied files. Workspace paths reject absolute paths and traversal; the workspace is limited to 30 files and 300000 total characters. Changes are returned in `_studio.agent.workspace`. For execution, configure the isolated remote runner described below. The gateway never evaluates model-generated source code in its own process. The legacy Termux queue remains available only when no remote runner URL is configured.

## Code-X candidate model benchmark

The benchmark compares four currently listed free OpenRouter coding candidates: `z-ai/glm-5.3:free`, `particle-ai/particle-1:free`, `recursive/flint-v1.1:free`, and `nvidia/nemotron-3.5-lightning:free`. Override the list with comma-separated `CODE_BENCHMARK_MODELS` values.

It evaluates stable grouping, async single-flight cache correctness, strict bounded configuration parsing, and MessengerBotR Rhino ES5 compatibility. The first three Node.js implementations and candidate-authored `node:test` suites are run against independent hidden tests in separate network-disabled Docker containers with resource limits. The implementation must use CommonJS; the candidate test suite must use `node:test`, `node:assert/strict`, and `require('./implementation.js')`. The Rhino task is statically checked only because this CI environment does not provide the MessengerBotR API2 runtime.

Run manually with `OPENROUTER_API_KEY` in the environment:

```sh
cd backend
npm test
npm run check
docker pull node:22-alpine
npm run benchmark:code-models
```

A GitHub Actions workflow also runs on demand or when benchmark files are pushed to `feature/nexus99-gateway`; it uses the repository secret `OPENROUTER_API_KEY` and uploads the JSON report as an artifact. Requests are sequential and spaced by 3.5 seconds. Transient network failures and HTTP 408/500/502/503/504 responses get at most one retry with a 1-second backoff. If a candidate still fails, the benchmark skips that candidate's remaining cases and continues with the next candidate. HTTP 429 is not retried: the run-level circuit-breaker stops all remaining requests to avoid consuming more free-tier quota. The report records attempts, skipped cases, the triggering model/case, sanitized provider error code, parsed `Retry-After`, and candidates skipped by the run-level circuit-breaker. The key and raw provider error body are never written to the report.

Report version 4 separates availability, quality, and coverage. A candidate receives `score_percent` only when every case completes. Incomplete runs expose `partial_score_percent` and `coverage_percent`; transport failures never count as quality failures, and candidates that were never queried retain null scores. A run stopped by HTTP 429 is marked `inconclusive_provider_rate_limited`; it is not treated as a zero-quality result. Scores combine explicit static checks with independent execution results. This is a small reproducible screening suite, not a universal coding benchmark; review the generated output and repeated runs before changing production routing. Free-model availability and aliases can change.

## Nexus-99 capability benchmark

Run the formal-logic, probability, debate, code-implementation, concurrent-debugging, and MessengerBot Rhino ES5 checks:

```sh
cd ~/studio-auto-reply/backend
export STUDIO_API_TOKEN="$(cat "$HOME/.studio-api-token")"
node benchmarks/nexus99-run.js
unset STUDIO_API_TOKEN
```

The report is written with restrictive permissions under `benchmarks/results/`. It records the upstream provider/model and structural checks. It is not an IQ test or a psychometric score; manually review correctness, counterexamples, code validity, and compatibility. Run at least three times against the same upstream model before comparing results.

## Isolated remote execution (recommended)

The repository includes a separate Docker-based runner under `runner/`. It must run on a dedicated, disposable Linux VM with Docker Engine; do not deploy it inside the Render gateway or colocate it with sensitive workloads. Its Docker socket grants host-root-equivalent control, so the VM must contain no unrelated secrets or services.

1. Follow `runner/README.md` to install Docker, pull `node:22-alpine`, and start the runner behind a trusted HTTPS reverse proxy.
2. Set `CODE_RUNNER_URL=https://YOUR-RUNNER/v1/execute` and a matching long random `CODE_RUNNER_TOKEN` in the Render gateway environment.
3. When `CODE_RUNNER_URL` is configured, the gateway sends bounded execution requests directly to that runner and does not fall back to Termux if the remote runner fails.

The remote runner executes each job in a fresh container with no network, a read-only root filesystem, a non-root user, dropped Linux capabilities, memory/CPU/process limits, an output cap and a timeout. This is defense in depth, not a formal guarantee against container-runtime or kernel vulnerabilities. The gateway-to-runner call has an explicit timeout, rejects redirects, and does not expose runner error bodies.

## Legacy Termux execution worker

Termux remains an optional fallback only when `CODE_RUNNER_URL` is not configured. It uses a bounded in-memory queue and outbound HTTPS polling. The queue is lost on gateway restart, and execution is not sandboxed: a submitted script can access files, credentials and network resources available to the Android user. Do not use this path for untrusted code.\n\n## Current integration boundary

The Android app still calls its configured provider directly. This backend is not connected to Android yet. The next integration change should add an opt-in STUDIO Gateway endpoint setting and preserve the current direct-provider path as a rollback option. Do not put provider keys in the Android app or repository.


## Code-X quality target: Claude Opus 5.5-class

The target is an aspirational capability benchmark, not a claim that Code-X uses Claude or has already reached equivalent performance. The evaluation dimensions are:

1. Repository-level reasoning: follow existing architecture and constraints across files.
2. Root-cause debugging: reproduce a failure, isolate the cause, and add a regression test.
3. Implementation correctness: satisfy functional requirements and boundary cases.
4. Test design and execution: create independent tests and report actual execution evidence.
5. Security and concurrency: handle untrusted inputs, races, resource limits, and failure cleanup.
6. Multi-step agent reliability: plan, inspect, edit, run checks, interpret failures, and iterate without losing state.
7. Maintainability and change safety: minimize scope, preserve compatibility, and make rollback straightforward.

A single model response or one benchmark run is insufficient to claim attainment. The acceptance gate requires at least three independent runs per candidate, executable hidden tests for implementation tasks, explicit separation of provider availability failures from quality scores, and human review of correctness and maintainability. Static keyword checks are diagnostic signals only and must not be treated as proof of correctness.

The benchmark report includes a `quality_target` descriptor so results remain clearly labeled as aspirational until the acceptance gate is met. Production routing must not change solely because a candidate wins one run.
