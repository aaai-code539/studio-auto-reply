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
4. Optionally set `OPENROUTER_API_KEY` and a real `OPENROUTER_MODEL` available to the account. Code-X requires this pair to use its preferred route; Groq is the configured fallback.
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
| `studio-nexus-99` | Groq | OpenRouter |
| `studio-code-x` | OpenRouter | Groq |

Code-X uses the exact `OPENROUTER_MODEL` configured by the operator; no provider model ID is guessed. Both routes use only configured providers. Fallback occurs only for network/time-out failures and transient HTTP statuses (408, 409, 425, 429, 5xx). Authentication and validation failures are not retried.

## Operational safeguards

- Provider keys and the STUDIO client token remain server-side.
- Request bodies and message content are not logged.
- Body size, message count, message length, timeout, and per-process IP rate limits are bounded.
- Upstream error bodies are not returned to clients.
- Usage is passed through only when the provider reports it. A missing usage field is not estimated or fabricated.
- The in-memory rate limiter is per process; use a shared store or gateway-level rate limiter before running multiple replicas.
- Configure CORS only for known browser origins. Native Android clients do not require CORS.
- This first milestone is a model gateway, not yet an autonomous tool-using agent or sandbox. Tool execution must be added separately with explicit allowlists, isolation, and resource limits.

## Current integration boundary

The Android app still calls its configured provider directly. This backend is not connected to Android yet. The next integration change should add an opt-in STUDIO Gateway endpoint setting and preserve the current direct-provider path as a rollback option. Do not put provider keys in the Android app or repository.
