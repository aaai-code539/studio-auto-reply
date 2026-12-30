const http = require("node:http");
const crypto = require("node:crypto");
const { spawn } = require("node:child_process");

const HOST = process.env.HOST || "0.0.0.0";
const PORT = Number(process.env.PORT || 8788);
const RUNNER_TOKEN = process.env.CODE_RUNNER_TOKEN || "";
const MAX_BODY_BYTES = 24000;
const MAX_CODE_CHARS = 20000;
const MAX_OUTPUT_CHARS = 16000;
const EXECUTION_TIMEOUT_MS = 7000;
const MAX_CONCURRENT_JOBS = 2;
const state = { activeJobs: 0 };

function sendJson(response, status, body) {
  response.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store",
    "x-content-type-options": "nosniff"
  });
  response.end(JSON.stringify(body));
}

function safeTokenEqual(expected, supplied) {
  if (!expected || !supplied) return false;
  const left = Buffer.from(expected);
  const right = Buffer.from(supplied);
  return left.length === right.length && crypto.timingSafeEqual(left, right);
}

async function readJson(request) {
  if (!(request.headers["content-type"] || "").toLowerCase().startsWith("application/json")) {
    const error = new Error("Content-Type must be application/json.");
    error.statusCode = 415;
    throw error;
  }
  const chunks = [];
  let size = 0;
  for await (const chunk of request) {
    size += chunk.length;
    if (size > MAX_BODY_BYTES) {
      const error = new Error("Request body is too large.");
      error.statusCode = 413;
      throw error;
    }
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } catch (cause) {
    const error = new Error("Request body must be valid JSON.", { cause });
    error.statusCode = 400;
    throw error;
  }
}

function killContainer(name) {
  return new Promise((resolve, reject) => {
    const killer = spawn("docker", ["kill", name], { stdio: "ignore" });
    killer.once("error", reject);
    killer.once("close", (code) => {
      if (code === 0) resolve();
      else reject(new Error("Docker could not stop the execution container."));
    });
  });
}

function executeJavaScript(code) {
  return new Promise((resolve, reject) => {
    const name = `studio-job-${crypto.randomUUID()}`;
    const args = [
      "run", "--rm", "--pull=never", "--name", name,
      "--network", "none",
      "--memory", "128m", "--memory-swap", "128m",
      "--cpus", "0.5", "--pids-limit", "32",
      "--read-only", "--cap-drop", "ALL",
      "--security-opt", "no-new-privileges",
      "--user", "65534:65534",
      "--tmpfs", "/tmp:rw,noexec,nosuid,size=16m",
      "--ulimit", "cpu=5:5",
      "--ulimit", "fsize=1048576:1048576",
      "node:22-alpine", "node", "-"
    ];
    const startedAt = Date.now();
    const child = spawn("docker", args, { stdio: ["pipe", "pipe", "pipe"] });
    let stdout = "";
    let stderr = "";
    let timedOut = false;
    let outputExceeded = false;
    let settled = false;

    const finish = (error, code) => {
      if (settled) return;
      settled = true;
      clearTimeout(timeout);
      if (error) {
        reject(error);
        return;
      }
      resolve({
        stdout,
        stderr,
        exitCode: Number.isInteger(code) ? code : 1,
        timedOut,
        durationMs: Date.now() - startedAt
      });
    };

    const stop = () => killContainer(name).catch((error) => {
      console.error(JSON.stringify({ event: "container_kill_error", message: error.message }));
      child.kill("SIGTERM");
    });
    const timeout = setTimeout(() => {
      timedOut = true;
      stop();
    }, EXECUTION_TIMEOUT_MS);

    child.stdout.setEncoding("utf8");
    child.stderr.setEncoding("utf8");
    child.stdout.on("data", (chunk) => {
      if (outputExceeded) return;
      if (stdout.length + chunk.length > MAX_OUTPUT_CHARS) {
        stdout += chunk.slice(0, Math.max(0, MAX_OUTPUT_CHARS - stdout.length));
        outputExceeded = true;
        stderr = "Output limit exceeded.";
        stop();
        return;
      }
      stdout += chunk;
    });
    child.stderr.on("data", (chunk) => {
      if (outputExceeded) return;
      if (stderr.length + chunk.length > MAX_OUTPUT_CHARS) {
        stderr += chunk.slice(0, Math.max(0, MAX_OUTPUT_CHARS - stderr.length));
        outputExceeded = true;
        stop();
        return;
      }
      stderr += chunk;
    });
    child.once("error", (error) => finish(new Error("Docker execution could not start.", { cause: error })));
    child.once("close", (code) => {
      if (outputExceeded && !stderr) stderr = "Output limit exceeded.";
      finish(null, code);
    });
    child.stdin.once("error", (error) => {
      console.warn(JSON.stringify({ event: "container_stdin_closed", message: error.message }));
    });
    child.stdin.end(code);
  });
}


async function handle(request, response) {
  const pathname = new URL(request.url, "http://localhost").pathname;
  if (request.method === "GET" && pathname === "/health") {
    sendJson(response, 200, { status: "ok", service: "studio-isolated-runner" });
    return;
  }
  if (request.method !== "POST" || pathname !== "/v1/execute") {
    sendJson(response, 404, { error: "Not found." });
    return;
  }
  const authorization = request.headers.authorization || "";
  const token = authorization.startsWith("Bearer ") ? authorization.slice(7) : "";
  if (!safeTokenEqual(RUNNER_TOKEN, token)) {
    sendJson(response, 401, { error: "Unauthorized." });
    return;
  }
  if (state.activeJobs >= MAX_CONCURRENT_JOBS) {
    sendJson(response, 429, { error: "Execution capacity is busy." });
    return;
  }

  state.activeJobs += 1;
  try {
    const body = await readJson(request);
    if (!body || typeof body !== "object" || Array.isArray(body) ||
        body.language !== "javascript" || typeof body.code !== "string" ||
        body.code.length < 1 || body.code.length > MAX_CODE_CHARS) {
      sendJson(response, 400, { error: "Only JavaScript source up to 20000 characters is supported." });
      return;
    }
    const result = await executeJavaScript(body.code);
    sendJson(response, 200, result);
  } catch (error) {
    if (Number.isInteger(error.statusCode)) {
      sendJson(response, error.statusCode, { error: error.message });
    } else {
      console.error(JSON.stringify({ event: "execution_error", message: error.message }));
      sendJson(response, 503, { error: "Execution environment unavailable." });
    }
  } finally {
    state.activeJobs -= 1;
  }
}

const server = http.createServer((request, response) => {
  handle(request, response).catch((error) => {
    console.error(JSON.stringify({ event: "runner_request_error", message: error.message }));
    if (!response.headersSent) sendJson(response, 500, { error: "Internal runner error." });
    else response.destroy();
  });
});

if (!RUNNER_TOKEN) {
  throw new Error("CODE_RUNNER_TOKEN must be configured.");
}
if (!Number.isSafeInteger(PORT) || PORT < 1 || PORT > 65535) {
  throw new Error("PORT must be a valid TCP port.");
}
server.requestTimeout = 10000;
server.headersTimeout = 5000;
server.listen(PORT, HOST, () => {
  console.info(`STUDIO isolated runner listening on ${HOST}:${PORT}`);
});
