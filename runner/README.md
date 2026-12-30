# STUDIO isolated code runner

This is a separate execution service. Do not deploy it inside the Render gateway process.

## Security boundary

Each job runs in a fresh `node:22-alpine` Docker container with:
- no network (`--network none`);
- 256 MiB memory, 0.5 CPU, 32 process limit and a 7-second wall-clock timeout;
- read-only root filesystem, non-root UID, no Linux capabilities and no-new-privileges;
- a 16 MiB `/tmp` tmpfs with execution disabled;
- no gateway API keys, provider credentials, host directories or user workspace mounts;
- bounded source (20,000 characters), output (16,000 characters), request body and two concurrent jobs.

This is a defense-in-depth container boundary, not a formal proof against container-runtime or kernel vulnerabilities. Run it on a dedicated, disposable Linux VM with Docker; do not colocate sensitive workloads. The runner API itself has access to the Docker socket, which is effectively host-root access. Keep the API private behind HTTPS, firewall it, use a unique token, and never expose the Docker socket over TCP.

## Deploy on a dedicated Linux VM

1. Install Docker Engine and Docker Compose.
2. Pull the execution image before starting the API:
   `docker pull node:22-alpine`
3. Copy `.env.example` to `.env` and set a long random `CODE_RUNNER_TOKEN`.
4. Start the service: `docker compose up -d --build`.
5. Put a trusted HTTPS reverse proxy in front of localhost port 8788. Allow only the gateway to reach it where your infrastructure supports source restrictions.
6. Set the gateway's `CODE_RUNNER_URL` to the HTTPS URL and `CODE_RUNNER_TOKEN` to the exact same secret.

The gateway's Code-X agent invokes `POST /v1/execute` with `{ "language": "javascript", "code": "..." }`. The response contains `stdout`, `stderr`, `exitCode`, `timedOut` and `durationMs`. Workspace execution accepts `files`, `entrypoint` and `mode` (`script` or `test`) alongside `language`.

The runner supports JavaScript only. The gateway and runner share a strict JSON contract with explicit source, workspace, timeout and output bounds. It accepts either a single source snippet or a bounded virtual workspace (up to 30 files and 300000 characters) with a script entrypoint or Node's built-in `--test` mode. Workspace files are written only into the job container's temporary filesystem. It does not run npm installs, shell scripts, builds or arbitrary commands.
