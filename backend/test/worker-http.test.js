const test = require("node:test");
const assert = require("node:assert/strict");
const { spawn } = require("node:child_process");
const net = require("node:net");
const path = require("node:path");

async function findAvailablePort() {
  const listener = net.createServer();
  await new Promise((resolve, reject) => {
    listener.once("error", reject);
    listener.listen(0, "127.0.0.1", resolve);
  });
  const address = listener.address();
  await new Promise((resolve, reject) => {
    listener.close((error) => error ? reject(error) : resolve());
  });
  return address.port;
}

async function waitForHealth(baseUrl, child, getLogs) {
  for (let attempt = 0; attempt < 60; attempt += 1) {
    if (child.exitCode !== null) {
      throw new Error("Gateway exited before becoming healthy. " + getLogs());
    }
    try {
      const response = await fetch(baseUrl + "/health", {
        signal: AbortSignal.timeout(500)
      });
      if (response.ok) return;
    } catch {
      // The child may still be starting.
    }
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
  throw new Error("Gateway did not become healthy. " + getLogs());
}

test("worker HTTP endpoints enforce authentication and validate job results", async () => {
  const port = await findAvailablePort();
  const baseUrl = `http://127.0.0.1:${port}`;
  const workerToken = "integration-test-worker-token";
  const child = spawn(process.execPath, [path.join(__dirname, "../src/server.js")], {
    cwd: path.join(__dirname, ".."),
    env: {
      ...process.env,
      HOST: "127.0.0.1",
      PORT: String(port),
      CODE_WORKER_TOKEN: workerToken,
      STUDIO_API_TOKEN: "integration-test-api-token",
      CODE_EXECUTION_TIMEOUT_MS: "1000"
    },
    stdio: ["ignore", "pipe", "pipe"]
  });

  let logs = "";
  child.stdout.setEncoding("utf8");
  child.stderr.setEncoding("utf8");
  child.stdout.on("data", (chunk) => { logs += chunk; });
  child.stderr.on("data", (chunk) => { logs += chunk; });

  try {
    await waitForHealth(baseUrl, child, () => logs);

    const unauthorizedNext = await fetch(baseUrl + "/internal/worker/jobs/next");
    assert.equal(unauthorizedNext.status, 401);

    const emptyNext = await fetch(baseUrl + "/internal/worker/jobs/next", {
      headers: { authorization: `Bearer ${workerToken}` }
    });
    assert.equal(emptyNext.status, 204);

    const unauthorizedResult = await fetch(
      baseUrl + "/internal/worker/jobs/00000000-0000-4000-8000-000000000000/result",
      {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ lease: "lease", ok: false, error: "failed" })
      }
    );
    assert.equal(unauthorizedResult.status, 401);

    const invalidBody = await fetch(
      baseUrl + "/internal/worker/jobs/00000000-0000-4000-8000-000000000000/result",
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${workerToken}`,
          "content-type": "application/json"
        },
        body: JSON.stringify({ lease: "", ok: "yes" })
      }
    );
    assert.equal(invalidBody.status, 400);

    const invalidExecutionResult = await fetch(
      baseUrl + "/internal/worker/jobs/00000000-0000-4000-8000-000000000000/result",
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${workerToken}`,
          "content-type": "application/json"
        },
        body: JSON.stringify({
          lease: "lease",
          ok: true,
          result: { stdout: 42 }
        })
      }
    );
    assert.equal(invalidExecutionResult.status, 400);

    const unknownJob = await fetch(
      baseUrl + "/internal/worker/jobs/00000000-0000-4000-8000-000000000000/result",
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${workerToken}`,
          "content-type": "application/json"
        },
        body: JSON.stringify({
          lease: "lease",
          ok: false,
          error: "worker failed"
        })
      }
    );
    assert.equal(unknownJob.status, 409);

    const malformedJobPath = await fetch(
      baseUrl + "/internal/worker/jobs/not-a-uuid/result",
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${workerToken}`,
          "content-type": "application/json"
        },
        body: JSON.stringify({
          lease: "lease",
          ok: false,
          error: "worker failed"
        })
      }
    );
    assert.equal(malformedJobPath.status, 404);
  } finally {
    if (child.exitCode === null) {
      child.kill("SIGTERM");
      await new Promise((resolve) => {
        child.once("exit", resolve);
      });
    }
  }
});
