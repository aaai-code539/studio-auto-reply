const http = require("node:http");
const crypto = require("node:crypto");
const { spawn } = require("node:child_process");

const HOST = process.env.HOST || "0.0.0.0";
const PORT = Number(process.env.PORT || 8788);
const RUNNER_TOKEN = process.env.CODE_RUNNER_TOKEN || "";
const MAX_BODY_BYTES = 2100000;
const MAX_CODE_CHARS = 20000;
const MAX_WORKSPACE_FILES = 30;
const MAX_WORKSPACE_FILE_CHARS = 50000;
const MAX_WORKSPACE_TOTAL_CHARS = 300000;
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

function createWorkspaceBootstrap(input) {
  const encoded = Buffer.from(JSON.stringify(input)).toString("base64");
  return [
    'const fs = require("node:fs");',
    'const path = require("node:path");',
    'const { spawnSync } = require("node:child_process");',
    'const payload = JSON.parse(Buffer.from("' + encoded + '", "base64").toString("utf8"));',
    'const root = "/tmp/studio-workspace";',
    'for (const [relativePath, content] of Object.entries(payload.files)) {',
    '  const destination = path.resolve(root, relativePath);',
    '  if (!destination.startsWith(root + path.sep)) throw new Error("Invalid workspace path.");',
    '  fs.mkdirSync(path.dirname(destination), { recursive: true });',
    '  fs.writeFileSync(destination, content, { encoding: "utf8", flag: "wx" });',
    '}',
    'const entrypoint = path.resolve(root, payload.entrypoint);',
    'const args = payload.mode === "test" ? ["--test", "--test-reporter=tap", entrypoint] : [entrypoint];',
    'const result = spawnSync(process.execPath, args, { cwd: root, encoding: "utf8", timeout: 6000, maxBuffer: 16000, env: { PATH: process.env.PATH, NODE_OPTIONS: "--max-old-space-size=96" } });',
    'process.stdout.write(String(result.stdout || "").slice(0, 16000));',
    'process.stderr.write(String(result.stderr || "").slice(0, 16000));',
    'if (result.error && result.error.code === "ETIMEDOUT") { process.stderr.write("\\nExecution timed out."); process.exitCode = 124; }',
    'else { process.exitCode = Number.isInteger(result.status) ? result.status : 1; }'
  ].join("\n");
}

function executeJavaScript(code, workspaceInput = null) {
  return new Promise((resolve, reject) => {
    const name = `studio-job-${crypto.randomUUID()}`;
    const args = [
      "run", "--rm", "--pull=never", "--name", name,
      "--network", "none",
      "--memory", "256m", "--memory-swap", "256m",
      "--cpus", "0.5", "--pids-limit", "32",
      "--read-only", "--cap-drop", "ALL",
      "--security-opt", "no-new-privileges",
      "--user", "65534:65534",
      "--tmpfs", "/tmp:rw,noexec,nosuid,size=16m",
      "--ulimit", "cpu=5:5",
      "--ulimit", "fsize=2000000:2000000",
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
        timedOut: timedOut || code === 124,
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
    child.stdin.end(workspaceInput ? createWorkspaceBootstrap(workspaceInput) : code);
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
        body.language !== "javascript") {
      sendJson(response, 400, { error: "Invalid JavaScript execution request." });
      return;
    }
    const keys = Object.keys(body).sort().join(",");
    let result;
    if (keys === "code,language" && typeof body.code === "string" &&
        body.code.length >= 1 && body.code.length <= MAX_CODE_CHARS) {
      result = await executeJavaScript(body.code);
    } else if (keys === "entrypoint,files,language,mode" &&
        body.files && typeof body.files === "object" && !Array.isArray(body.files) &&
        Object.keys(body.files).length >= 1 && Object.keys(body.files).length <= MAX_WORKSPACE_FILES &&
        typeof body.entrypoint === "string" && ["script", "test"].includes(body.mode)) {
      let totalChars = 0;
      let validFiles = true;
      for (const [filePath, content] of Object.entries(body.files)) {
        if (!filePath || filePath.length > 240 || filePath.startsWith("/") ||
            filePath.includes("\\") || filePath.includes("\0") || filePath.split("/").some((part) => !part || part === "." || part === "..") ||
            typeof content !== "string" || content.length > MAX_WORKSPACE_FILE_CHARS) {
          validFiles = false;
          break;
        }
        totalChars += content.length;
      }
      if (!validFiles || totalChars > MAX_WORKSPACE_TOTAL_CHARS ||
          !Object.prototype.hasOwnProperty.call(body.files, body.entrypoint)) {
        sendJson(response, 400, { error: "Workspace exceeds its limits or contains an invalid entrypoint." });
        return;
      }
      result = await executeJavaScript("", body);
    } else {
      sendJson(response, 400, { error: "Invalid JavaScript execution request." });
      return;
    }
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
