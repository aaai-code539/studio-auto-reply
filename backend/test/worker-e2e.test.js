const test = require("node:test");
const assert = require("node:assert/strict");
const { spawn } = require("node:child_process");
const net = require("node:net");
const fs = require("node:fs/promises");
const os = require("node:os");
const path = require("node:path");

async function availablePort() {
  const server = net.createServer();
  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(0, "127.0.0.1", resolve);
  });
  const port = server.address().port;
  await new Promise((resolve, reject) => {
    server.close((error) => error ? reject(error) : resolve());
  });
  return port;
}

async function waitForServer(baseUrl, child) {
  for (let attempt = 0; attempt < 80; attempt += 1) {
    if (child.exitCode !== null) throw new Error("Gateway exited during startup.");
    try {
      const response = await fetch(baseUrl + "/health", { signal: AbortSignal.timeout(500) });
      if (response.ok) return;
    } catch {
      // Wait for the child process to bind its port.
    }
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  throw new Error("Gateway startup timed out.");
}

test("Code-X request completes after a worker claims and returns the execution job", async () => {
  const port = await availablePort();
  const baseUrl = `http://127.0.0.1:${port}`;
  const workerToken = "e2e-worker-token";
  const apiToken = "e2e-api-token";
  const tempDir = await fs.mkdtemp(path.join(os.tmpdir(), "studio-worker-e2e-"));
  const preloadPath = path.join(tempDir, "mock-provider.cjs");
  const preload = [
    "const originalFetch = global.fetch;",
    "let providerCall = 0;",
    "global.fetch = async (input, init) => {",
    "  const url = typeof input === 'string' ? input : input.url;",
    "  if (url === 'https://openrouter.ai/api/v1/chat/completions') {",
    "    providerCall += 1;",
    "    const content = providerCall === 1",
    "      ? JSON.stringify({ tool: 'code_execute', input: { language: 'javascript', code: 'console.log(42)' } })",
    "      : JSON.stringify({ final: 'Worker execution verified: 42' });",
    "    return new Response(JSON.stringify({",
    "      choices: [{ message: { role: 'assistant', content }, finish_reason: 'stop' }],",
    "      usage: { prompt_tokens: 1, completion_tokens: 1, total_tokens: 2 }",
    "    }), { status: 200, headers: { 'content-type': 'application/json' } });",
    "  }",
    "  return originalFetch(input, init);",
    "};"
  ].join("\n");
  await fs.writeFile(preloadPath, preload, { mode: 0o600 });

  const child = spawn(process.execPath, [path.join(__dirname, "../src/server.js")], {
    cwd: path.join(__dirname, ".."),
    env: {
      ...process.env,
      HOST: "127.0.0.1",
      PORT: String(port),
      STUDIO_API_TOKEN: apiToken,
      CODE_WORKER_TOKEN: workerToken,
      OPENROUTER_API_KEY: "test-provider-key",
      OPENROUTER_MODEL: "test-model",
      NODE_OPTIONS: `--require=${preloadPath}`,
      CODE_EXECUTION_TIMEOUT_MS: "3000",
      REQUEST_TIMEOUT_MS: "10000"
    },
    stdio: ["ignore", "ignore", "pipe"]
  });

  let stderr = "";
  child.stderr.setEncoding("utf8");
  child.stderr.on("data", (chunk) => { stderr += chunk; });

  try {
    await waitForServer(baseUrl, child);

    const completionPromise = fetch(baseUrl + "/v1/chat/completions", {
      method: "POST",
      headers: {
        authorization: `Bearer ${apiToken}`,
        "content-type": "application/json"
      },
      body: JSON.stringify({
        model: "studio-code-x",
        agent: true,
        required_tools: ["code_execute"],
        messages: [{ role: "user", content: "Run console.log(42) and report the output." }]
      })
    });

    let job = null;
    for (let attempt = 0; attempt < 80 && !job; attempt += 1) {
      const response = await fetch(baseUrl + "/internal/worker/jobs/next", {
        headers: { authorization: `Bearer ${workerToken}` }
      });
      if (response.status === 200) {
        job = await response.json();
        break;
      }
      assert.equal(response.status, 204);
      await new Promise((resolve) => setTimeout(resolve, 25));
    }

    assert.ok(job, "worker should receive a queued execution job");
    assert.equal(job.payload.language, "javascript");
    assert.equal(job.payload.code, "console.log(42)");

    const workerResult = await fetch(
      baseUrl + "/internal/worker/jobs/" + encodeURIComponent(job.id) + "/result",
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${workerToken}`,
          "content-type": "application/json"
        },
        body: JSON.stringify({
          lease: job.lease,
          ok: true,
          result: {
            stdout: "42\\n",
            stderr: "",
            exitCode: 0,
            timedOut: false,
            durationMs: 3
          }
        })
      }
    );
    assert.equal(workerResult.status, 202);

    const completion = await completionPromise;
    assert.equal(completion.status, 200);
    const data = await completion.json();
    assert.equal(data.choices[0].message.content, "Worker execution verified: 42");
    assert.equal(data._studio.agent.toolCalls[0].tool, "code_execute");
  } finally {
    if (child.exitCode === null) {
      child.kill("SIGTERM");
      await new Promise((resolve) => child.once("exit", resolve));
    }
    await fs.rm(tempDir, { recursive: true, force: true });
  }
  assert.equal(stderr.includes("request_error"), false, stderr);
});
