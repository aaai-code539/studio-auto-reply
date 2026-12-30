# STUDIO Model Gateway

A separate Node.js API service for STUDIO Nexus-99 and Studio Code-X. It is isolated from the Android application; adding this directory does not change notification access or RemoteInput behavior.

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
  "model": "studio-nexus-99",
  "messages": [
    { "role": "user", "content": "Explain this function." }
  ],
  "temperature": 0.4,
  "max_tokens": 1200
}
```

Send `Authorization: Bearer YOUR_STUDIO_API_TOKEN`.

Supported aliases:

| Alias | Primary | Fallback |
|---|---|---|
| `studio-nexus-99` | Groq | OpenRouter (`OPENROUTER_FALLBACK_MODEL`) |
| `studio-code-x` | OpenRouter (`OPENROUTER_MODEL`) | Groq |

Code-X uses the exact `OPENROUTER_MODEL` configured by the operator; no provider model ID is guessed. Nexus-99 uses `OPENROUTER_FALLBACK_MODEL`, which may be set to OpenRouter's `openrouter/free` router. That router selects from currently available compatible free models, but free endpoints still have availability and rate limits and may return HTTP 429. Agent requests use JSON object mode; Groq GPT-OSS additionally uses hidden reasoning output and the supported `max_completion_tokens` parameter. Fallback occurs only for network/time-out failures and transient HTTP statuses (408, 409, 425, 429, 5xx). Authentication and validation failures are not retried.

## Operational safeguards

- Provider keys and the STUDIO client token remain server-side.
- Request bodies and message content are not logged.
- Body size, message count, message length, timeout, and per-process IP rate limits are bounded.
- Upstream error bodies are not returned to clients.
- Usage is passed through only when the provider reports it. A missing usage field is not estimated or fabricated.
- The in-memory rate limiter is per process; use a shared store or gateway-level rate limiter before running multiple replicas.
- Configure CORS only for known browser origins. Native Android clients do not require CORS.
- Nexus-99 agent mode has a bounded orchestration loop with an allowlisted calculator and static code-pattern checks. Code-X can additionally receive a bounded in-memory virtual workspace (`workspace` object) and use `workspace_list`, `workspace_read`, and `workspace_write` tools to inspect and revise supplied files. Workspace paths reject absolute paths and traversal; the workspace is limited to 30 files and 300000 total characters. Changes are returned in `_studio.agent.workspace`. When a separately hosted runner is configured, Code-X can call `code_execute` for snippets and `workspace_execute` to run a workspace entrypoint or Node built-in tests in a dedicated Docker container. The gateway itself never executes generated code. The runner is optional and fails closed when not configured.

## Optional isolated execution runner\n\nThe runner service lives in `runner/` and must be deployed separately on a dedicated, disposable Linux VM with Docker. Follow `runner/README.md`; do not mount the Docker socket into the Render gateway. Configure `CODE_RUNNER_URL`, `CODE_RUNNER_TOKEN`, and optionally `CODE_EXECUTION_TIMEOUT_MS` in the gateway environment. The runner supports JavaScript only, with no network, 256 MiB memory, 0.5 CPU, a 32-process limit, 7-second execution timeout, 16,000-character output cap, and two concurrent jobs. Workspace execution supports up to 30 files and 300000 characters; it does not install npm dependencies or run arbitrary shell/build commands. This is defense-in-depth container isolation, not a guarantee against container-runtime or kernel escapes.\n\n## Current integration boundary

The Android app still calls its configured provider directly. This backend is not connected to Android yet. The next integration change should add an opt-in STUDIO Gateway endpoint setting and preserve the current direct-provider path as a rollback option. Do not put provider keys in the Android app or repository.
