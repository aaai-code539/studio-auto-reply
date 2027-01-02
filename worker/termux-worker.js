const fs = require("node:fs/promises");
const os = require("node:os");
const path = require("node:path");
const { spawn } = require("node:child_process");

const GATEWAY_URL = process.env.CODE_WORKER_URL || "";
const WORKER_TOKEN = process.env.CODE_WORKER_TOKEN || "";
const POLL_INTERVAL_MS = 500;
const EXECUTION_TIMEOUT_MS = 8000;
const MAX_OUTPUT_CHARS = 16000;

function delay(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function safeWorkspacePath(root, relativePath) {
  if (typeof relativePath !== "string" || relativePath.length > 240 ||
      relativePath.startsWith("/") || relativePath.includes("\\") ||
      relativePath.includes("\0") ||
      relativePath.split("/").some((part) => !part || part === "." || part === "..")) {
    throw new Error("Invalid workspace path.");
  }
  const resolved = path.resolve(root, relativePath);
  if (!resolved.startsWith(root + path.sep)) throw new Error("Workspace path escapes its root.");
  return resolved;
}

async function executeJob(payload) {
  const tempRoot = await fs.mkdtemp(path.join(os.tmpdir(), "studio-code-x-"));
  try {
    let entrypoint;
    let mode = "script";
    if (typeof payload.code === "string") {
      entrypoint = path.join(tempRoot, "main.js");
      await fs.writeFile(entrypoint, payload.code, { encoding: "utf8", flag: "wx", mode: 0o600 });
    } else if (payload.files && typeof payload.files === "object" &&
        typeof payload.entrypoint === "string" && ["script", "test"].includes(payload.mode)) {
      for (const [relativePath, source] of Object.entries(payload.files)) {
        if (typeof source !== "string") throw new Error("Invalid workspace source.");
        const target = safeWorkspacePath(tempRoot, relativePath);
        await fs.mkdir(path.dirname(target), { recursive: true, mode: 0o700 });
        await fs.writeFile(target, source, { encoding: "utf8", flag: "wx", mode: 0o600 });
      }
      entrypoint = safeWorkspacePath(tempRoot, payload.entrypoint);
      mode = payload.mode;
    } else {
      throw new Error("Unsupported execution payload.");
    }

    const args = mode === "test" ? ["--test", entrypoint] : [entrypoint];
    return await new Promise((resolve, reject) => {
      const child = spawn(process.execPath, args, {
        cwd: tempRoot,
        env: {
          PATH: process.env.PATH || "",
          TMPDIR: tempRoot,
          NODE_ENV: "test"
        },
        stdio: ["ignore", "pipe", "pipe"]
      });
      let stdout = "";
      let stderr = "";
      let outputExceeded = false;
      let timedOut = false;
      const startedAt = Date.now();
      const timer = setTimeout(() => {
        timedOut = true;
        child.kill("SIGKILL");
      }, EXECUTION_TIMEOUT_MS);

      function collect(stream, chunk) {
        const target = stream === "stdout" ? stdout : stderr;
        const remaining = MAX_OUTPUT_CHARS - target.length;
        const text = chunk.toString("utf8");
        const next = target + text.slice(0, Math.max(0, remaining));
        if (stream === "stdout") stdout = next;
        else stderr = next;
        if (text.length > remaining && !outputExceeded) {
          outputExceeded = true;
          child.kill("SIGKILL");
        }
      }

      child.stdout.on("data", (chunk) => collect("stdout", chunk));
      child.stderr.on("data", (chunk) => collect("stderr", chunk));
      child.once("error", (error) => {
        clearTimeout(timer);
        reject(error);
      });
      child.once("close", (code) => {
        clearTimeout(timer);
        resolve({
          stdout,
          stderr: outputExceeded ? (stderr + "\\n[output limit reached]").slice(0, MAX_OUTPUT_CHARS) : stderr,
          exitCode: Number.isInteger(code) ? code : 1,
          timedOut,
          durationMs: Date.now() - startedAt
        });
      });
    });
  } finally {
    await fs.rm(tempRoot, { recursive: true, force: true });
  }
}

async function request(url, options) {
  const response = await fetch(url, options);
  if (response.status === 204) return null;
  if (!response.ok) throw new Error("Gateway worker request failed with HTTP " + response.status);
  return response.json();
}

async function runWorker() {
  if (!GATEWAY_URL || !WORKER_TOKEN) {
    throw new Error("Set CODE_WORKER_URL and CODE_WORKER_TOKEN before starting the worker.");
  }
  if (process.env.STUDIO_TRUST_CODE_EXECUTION !== "YES") {
    throw new Error("Execution is disabled. Set STUDIO_TRUST_CODE_EXECUTION=YES only if you trust every submitted script.");
  }
  const baseUrl = new URL(GATEWAY_URL);
  if (baseUrl.protocol !== "https:" &&
      !(baseUrl.protocol === "http:" && ["localhost", "127.0.0.1"].includes(baseUrl.hostname))) {
    throw new Error("CODE_WORKER_URL must use HTTPS.");
  }
  console.warn("WARNING: Termux execution is not sandboxed. Submitted code can access files and network resources available to this Android user.");

  while (true) {
    try {
      const job = await request(new URL("/internal/worker/jobs/next", baseUrl), {
        method: "GET",
        headers: { authorization: "Bearer " + WORKER_TOKEN }
      });
      if (!job) {
        await delay(POLL_INTERVAL_MS);
        continue;
      }
      let body;
      try {
        const result = await executeJob(job.payload);
        body = { lease: job.lease, ok: true, result };
      } catch (error) {
        body = { lease: job.lease, ok: false, error: error.message };
      }
      await request(new URL("/internal/worker/jobs/" + encodeURIComponent(job.id) + "/result", baseUrl), {
        method: "POST",
        headers: {
          authorization: "Bearer " + WORKER_TOKEN,
          "content-type": "application/json"
        },
        body: JSON.stringify(body)
      });
    } catch (error) {
      console.error("Worker error:", error.message);
      await delay(2000);
    }
  }
}

runWorker().catch((error) => {
  console.error(error.message);
  process.exitCode = 1;
});
