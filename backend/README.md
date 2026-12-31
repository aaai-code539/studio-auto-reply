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
- Nexus-99 agent mode has a bounded orchestration loop with an allowlisted calculator and static code-pattern checks. Code-X can additionally receive a bounded in-memory virtual workspace (`workspace` object) and use `workspace_list`, `workspace_read`, and `workspace_write` tools to inspect and revise supplied files. Workspace paths reject absolute paths and traversal; the workspace is limited to 30 files and 300000 total characters. Changes are returned in `_studio.agent.workspace`. When the Termux worker is connected, Code-X can call `code_execute` for snippets and `workspace_execute` to run a workspace entrypoint or Node built-in tests on the Android device. The gateway itself never executes generated code. Execution fails closed when the worker is not connected, and Termux execution is not sandboxed.

## Nexus-99 capability benchmark

Run the formal-logic, probability, debate, code-implementation, concurrent-debugging, and MessengerBot Rhino ES5 checks:

```sh
cd ~/studio-auto-reply/backend
export STUDIO_API_TOKEN="$(cat "$HOME/.studio-api-token")"
node benchmarks/nexus99-run.js
unset STUDIO_API_TOKEN
```

The report is written with restrictive permissions under `benchmarks/results/`. It records the upstream provider/model and structural checks. It is not an IQ test or a psychometric score; manually review correctness, counterexamples, code validity, and compatibility. Run at least three times against the same upstream model before comparing results.

## Termux execution worker

Code-X execution is handled by an in-memory queue in the gateway. Android Termux initiates outbound HTTPS polling, so no public inbound port or tunnel is required.

1. Set a unique random `CODE_WORKER_TOKEN` in the Render service environment.
2. Set the same token in Termux, along with `CODE_WORKER_URL=https://YOUR-GATEWAY`.
3. Start `node worker/termux-worker.js` only when you intend to allow execution, with `STUDIO_TRUST_CODE_EXECUTION=YES`.

The worker uses a bounded queue (four pending jobs), lease tokens, a 15-second default job deadline, an 8-second process timeout, and a 16000-character output cap. It writes workspace files into a temporary directory and removes that directory after execution. It does not install packages.

**Security limitation:** Termux does not provide a Docker-equivalent sandbox here. A submitted script runs as the Android Termux user and can access files, credentials, and network resources available to that user. The opt-in environment flag is not a sandbox. Only start this worker for code you personally trust; do not expose the worker token or enable it for untrusted users. Android battery management, process suspension, or network loss can interrupt polling. The queue is in-memory, so pending jobs are lost on gateway restart.\n\n## Current integration boundary

The Android app still calls its configured provider directly. This backend is not connected to Android yet. The next integration change should add an opt-in STUDIO Gateway endpoint setting and preserve the current direct-provider path as a rollback option. Do not put provider keys in the Android app or repository.
