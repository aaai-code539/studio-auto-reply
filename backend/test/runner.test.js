const test = require("node:test");
const assert = require("node:assert/strict");
const { createCodeRunner } = require("../src/runner");
const { createJobQueue } = require("../src/job-queue");
const { loadConfig } = require("../src/config");

function successResult() {
  return { stdout: "42\\n", stderr: "", exitCode: 0, timedOut: false, durationMs: 12 };
}

function successfulTestResult() {
  return {
    stdout: [
      "TAP version 13",
      "# Subtest: adds",
      "ok 1 - adds",
      "1..1",
      "# tests 1",
      "# pass 1",
      "# fail 0",
      "# cancelled 0",
      "# skipped 0",
      "# todo 0"
    ].join("\\n"),
    stderr: "",
    exitCode: 0,
    timedOut: false,
    durationMs: 12
  };
}

test("runner submits bounded JavaScript to the Termux job queue", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({ language: "javascript", code: "console.log(42)" });
  const job = queue.claim();

  assert.deepEqual(job.payload, { language: "javascript", code: "console.log(42)" });
  assert.equal(queue.complete(job.id, job.lease, successResult()), true);
  const result = await pending;
  assert.equal(result.stdout, "42\\n");
  assert.equal(result.exitCode, 0);
});

test("runner rejects unsupported languages and oversized source", async () => {
  const execute = createCodeRunner({ queue: createJobQueue() });
  await assert.rejects(execute({ language: "python", code: "print(1)" }), /Only JavaScript/);
  await assert.rejects(execute({ language: "javascript", code: "x".repeat(20001) }), /Only JavaScript/);
});

test("runner fails closed when the worker queue is missing", async () => {
  const execute = createCodeRunner({ queue: null });
  await assert.rejects(execute({ language: "javascript", code: "1" }), /not configured/);
});

test("runner rejects malformed execution results", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({ language: "javascript", code: "1" });
  const job = queue.claim();
  queue.complete(job.id, job.lease, {});
  await assert.rejects(pending, /invalid result/);
});

test("runner forwards bounded workspace test payloads", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({
    language: "javascript",
    files: { "test/math.test.js": "require('node:test')('adds', () => {})" },
    entrypoint: "test/math.test.js",
    mode: "test"
  });
  const job = queue.claim();
  assert.equal(job.payload.entrypoint, "test/math.test.js");
  assert.equal(job.payload.mode, "test");
  queue.complete(job.id, job.lease, successfulTestResult());
  const result = await pending;
  assert.equal(result.exitCode, 0);
});

test("runner rejects an empty test file reported as a passing file wrapper", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({
    language: "javascript",
    files: { "test/noop.test.js": "console.log('no tests')" },
    entrypoint: "test/noop.test.js",
    mode: "test"
  });
  const job = queue.claim();
  queue.complete(job.id, job.lease, {
    stdout: [
      "TAP version 13",
      "# Subtest: noop.test.js",
      "ok 1 - noop.test.js",
      "1..1",
      "# tests 1",
      "# pass 1",
      "# fail 0",
      "# cancelled 0",
      "# skipped 0",
      "# todo 0"
    ].join("\\n"),
    stderr: "",
    exitCode: 0,
    timedOut: false,
    durationMs: 12
  });

  const result = await pending;
  assert.equal(result.exitCode, 1);
  assert.match(result.stderr, /at least one executed test case/);
});

test("runner rejects test suites with only skipped cases", async () => {
  const queue = createJobQueue({ timeoutMs: 1000 });
  const execute = createCodeRunner({ queue });
  const pending = execute({
    language: "javascript",
    files: { "test/skipped.test.js": "require('node:test')('skipped', { skip: true }, () => {})" },
    entrypoint: "test/skipped.test.js",
    mode: "test"
  });
  const job = queue.claim();
  queue.complete(job.id, job.lease, {
    stdout: [
      "TAP version 13",
      "# Subtest: skipped",
      "ok 1 - skipped # SKIP",
      "1..1",
      "# tests 1",
      "# pass 0",
      "# fail 0",
      "# cancelled 0",
      "# skipped 1",
      "# todo 0"
    ].join("\\n"),
    stderr: "",
    exitCode: 0,
    timedOut: false,
    durationMs: 12
  });

  const result = await pending;
  assert.equal(result.exitCode, 1);
  assert.match(result.stderr, /at least one executed test case/);
});

test("runner rejects workspace path traversal", async () => {
  const execute = createCodeRunner({ queue: createJobQueue() });
  await assert.rejects(execute({
    language: "javascript",
    files: { "../escape.js": "1" },
    entrypoint: "../escape.js",
    mode: "script"
  }), /invalid path or file/);
});

test("runner rejects missing workspace entrypoints and unknown payload fields", async () => {
  const execute = createCodeRunner({ queue: createJobQueue() });
  await assert.rejects(execute({
    language: "javascript",
    files: { "src/main.js": "1" },
    entrypoint: "missing.js",
    mode: "script"
  }), /entrypoint is missing/);
  await assert.rejects(execute({
    language: "javascript",
    code: "1",
    extra: true
  }), /Invalid JavaScript execution request/);
});

test("remote runner sends authenticated bounded requests and validates the result", async () => {
  let calledUrl = "";
  let calledOptions;
  const execute = createCodeRunner({
    queue: { submit: () => { throw new Error("remote mode must not use the Termux queue"); } },
    url: "https://runner.example/v1/execute",
    token: "remote-runner-test-token",
    timeoutMs: 1000,
    fetchImpl: async (url, options) => {
      calledUrl = url;
      calledOptions = options;
      return {
        ok: true,
        status: 200,
        text: async () => JSON.stringify(successResult())
      };
    }
  });

  const input = { language: "javascript", code: "console.log(42)" };
  const result = await execute(input);

  assert.equal(calledUrl, "https://runner.example/v1/execute");
  assert.equal(calledOptions.method, "POST");
  assert.equal(calledOptions.redirect, "error");
  assert.equal(calledOptions.headers.authorization, "Bearer remote-runner-test-token");
  assert.deepEqual(JSON.parse(calledOptions.body), input);
  assert.equal(result.exitCode, 0);
});

test("remote runner does not fall back to the Termux queue after an upstream error", async () => {
  let queueCalls = 0;
  const execute = createCodeRunner({
    queue: { submit: async () => { queueCalls += 1; } },
    url: "https://runner.example/v1/execute",
    token: "remote-runner-test-token",
    fetchImpl: async () => ({
      ok: false,
      status: 401,
      text: async () => JSON.stringify({ error: "private runner detail" })
    })
  });

  await assert.rejects(execute({ language: "javascript", code: "1" }), (error) => {
    assert.equal(error.statusCode, 502);
    assert.equal(error.message.includes("private runner detail"), false);
    return true;
  });
  assert.equal(queueCalls, 0);
});

test("remote runner maps a timeout and preserves its cause", async () => {
  const execute = createCodeRunner({
    url: "https://runner.example/v1/execute",
    token: "remote-runner-test-token",
    timeoutMs: 10,
    fetchImpl: async (_url, options) => new Promise((_resolve, reject) => {
      options.signal.addEventListener("abort", () => reject(new Error("aborted")), { once: true });
    })
  });

  await assert.rejects(execute({ language: "javascript", code: "1" }), (error) => {
    assert.equal(error.statusCode, 504);
    assert.equal(error.cause.message, "aborted");
    return true;
  });
});

test("remote runner rejects invalid response JSON and malformed results", async () => {
  const invalidJsonRunner = createCodeRunner({
    url: "https://runner.example/v1/execute",
    token: "remote-runner-test-token",
    fetchImpl: async () => ({ ok: true, status: 200, text: async () => "not-json" })
  });
  await assert.rejects(
    invalidJsonRunner({ language: "javascript", code: "1" }),
    /invalid JSON/
  );

  const malformedResultRunner = createCodeRunner({
    url: "https://runner.example/v1/execute",
    token: "remote-runner-test-token",
    fetchImpl: async () => ({ ok: true, status: 200, text: async () => JSON.stringify({ stdout: 42 }) })
  });
  await assert.rejects(
    malformedResultRunner({ language: "javascript", code: "1" }),
    /invalid result/
  );
});

test("remote runner configuration requires HTTPS and an authentication token", () => {
  assert.throws(
    () => loadConfig({ CODE_RUNNER_URL: "https://runner.example/v1/execute" }),
    /CODE_RUNNER_TOKEN is required/
  );
  assert.throws(
    () => loadConfig({
      CODE_RUNNER_URL: "http://runner.example/v1/execute",
      CODE_RUNNER_TOKEN: "test-token"
    }),
    /must use HTTPS/
  );
  assert.throws(
    () => loadConfig({
      CODE_RUNNER_URL: "https://runner.example/execute",
      CODE_RUNNER_TOKEN: "test-token"
    }),
    /point directly to \/v1\/execute/
  );

  const config = loadConfig({
    CODE_RUNNER_URL: "http://127.0.0.1:8788/v1/execute",
    CODE_RUNNER_TOKEN: "local-test-token"
  });
  assert.equal(config.codeRunnerUrl, "http://127.0.0.1:8788/v1/execute");
  assert.equal(config.codeRunnerToken, "local-test-token");
});
